package org.example.method;

import lombok.RequiredArgsConstructor;
import org.example.method.AhpWeights.AhpResult;
import org.example.model.EvaluationRequest;
import org.example.model.LoadPattern;
import org.example.model.Strategy;
import org.example.model.TcoPrices;
import org.example.repository.StrategyRepository;
import org.example.sim.CacheSimulator;
import org.example.sim.SimParams;
import org.example.sim.SimulationResult;
import org.example.sim.SimulationService;
import org.example.sim.SimulationService.SimulatedRun;
import org.example.sim.StrategySimProfile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Оркестратор многокритериального метода оценки и выбора архитектуры кэширования
 * (предмет исследования). Конвейер:
 * <ol>
 *   <li>имитационное моделирование каждой альтернативы на профиле нагрузки (§2.2);</li>
 *   <li>калькуляция TCO из телеметрических счётчиков (2.3) по заданным расценкам;</li>
 *   <li>приведение метрик к полезностям u_j(x) ∈ [0,1] (элемент MAUT, §2.1);</li>
 *   <li>некомпенсаторный фильтр свежести: альтернативы выше бизнес-порога исключаются (§2.3);</li>
 *   <li>веса критериев по AHP с контролем согласованности CR &lt; 0.1 (§2.1);</li>
 *   <li>скаляризация TOPSIS — основной агрегатор, взвешенная сумма (2.1) —
 *       перекрёстная проверка;</li>
 *   <li>множество Парето-оптимальных конфигураций и анализ устойчивости
 *       Монте-Карло при совместном варьировании весов и параметров нагрузки (§2.3).</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
public class EvaluationMethodService {

    public static final double DEFAULT_MAX_STALENESS_MIN = 5.0;

    private final StrategyRepository strategyRepository;
    private final SimulationService simulationService;

    /** Прогон альтернативы в заданных условиях: телеметрия и стоимость до применения фильтра свежести. */
    private record Assessment(SimulatedRun run, TcoCalculator.TcoBreakdown tco,
                              TcoCalculator.TcoBreakdown tcoNoCache, double avgStalenessMin) {
    }

    /** Внутреннее представление допустимой (не отклонённой фильтром) альтернативы. */
    private record Candidate(
            Strategy strategy,
            Assessment assessment,
            double[] utility,      // [u_lat, u_hit, u_tco, u_stale, u_share]
            double[] aspectUtils   // [U_perf, U_econ, U_cons]
    ) {
        String name() {
            return strategy.getName();
        }
    }

    @Transactional
    public EvaluationReport evaluate(EvaluationRequest request) {
        if (request.loadPattern() == null) {
            throw new IllegalArgumentException("Не указан профиль нагрузки (loadPattern)");
        }
        validatePrices(request.tcoPrices());
        List<Strategy> ordered = loadStrategies(request.strategyIds());
        // Баллы «Обзора» сопоставимы только внутри одного запуска метода, поэтому обновляются
        // лишь при полном сравнении справочника — иначе на графике смешивались бы оценки разных запусков
        boolean fullComparison = ordered.size() == strategyRepository.count();

        double threshold = request.maxAllowedStalenessMin() != null && request.maxAllowedStalenessMin() > 0
                ? request.maxAllowedStalenessMin() : DEFAULT_MAX_STALENESS_MIN;
        TcoPrices prices = request.tcoPrices() != null ? request.tcoPrices() : TcoPrices.defaults();
        SimParams simParams = request.simParams() != null ? request.simParams() : SimParams.defaults();

        // ---- AHP: веса аспектов из парных сравнений (CR-контроль внутри) ----
        double[][] ahpMatrix = request.ahpMatrix() != null ? request.ahpMatrix() : AhpWeights.identity();
        AhpResult ahp = AhpWeights.compute(ahpMatrix);
        double[] leafWeights = AhpWeights.leafWeights(ahp.aspectWeights());

        // ---- Базовый сценарий: симуляция, TCO, матрица полезностей, фильтр свежести ----
        List<Candidate> accepted = new ArrayList<>();
        List<EvaluationReport.Rejected> rejected = new ArrayList<>();
        for (Strategy strategy : ordered) {
            Assessment assessment = assess(strategy, request.loadPattern(), simParams, prices);
            if (assessment.avgStalenessMin() > threshold) {
                // Некомпенсаторное исключение (§2.3): свежесть не компенсируется
                // производительностью или экономикой
                rejected.add(new EvaluationReport.Rejected(
                        strategy.getName(), assessment.avgStalenessMin(), threshold,
                        String.format("Среднее устаревание %.2f мин превышает бизнес-порог %.2f мин",
                                assessment.avgStalenessMin(), threshold)));
                continue;
            }
            accepted.add(toCandidate(strategy, assessment, threshold));
        }

        EvaluationReport report = buildReport(request.loadPattern(), simParams, prices,
                threshold, ahp, leafWeights, accepted, rejected);
        if (fullComparison) {
            applyScores(ordered, report);
        }
        return report;
    }

    /** Профиль устойчивости: оценка по полной матрице сценариев нагрузки (введение, §2.3). */
    @Transactional
    public Map<LoadPattern, EvaluationReport> evaluateMatrix(EvaluationRequest baseRequest) {
        Map<LoadPattern, EvaluationReport> matrix = new LinkedHashMap<>();
        for (LoadPattern pattern : LoadPattern.values()) {
            EvaluationRequest perScenario = new EvaluationRequest(
                    baseRequest.strategyIds(),
                    pattern,
                    baseRequest.simParams(),
                    baseRequest.ahpMatrix(),
                    baseRequest.tcoPrices(),
                    baseRequest.maxAllowedStalenessMin());
            matrix.put(pattern, evaluate(perScenario));
        }
        return matrix;
    }

    // ---- Оценка альтернативы в заданных условиях ----

    private Assessment assess(Strategy strategy, LoadPattern pattern, SimParams params, TcoPrices prices) {
        SimulatedRun run = simulationService.simulateForStrategy(strategy, pattern, params);
        return new Assessment(run,
                TcoCalculator.monthly(run.simulation(), params, StrategySimProfile.forType(strategy.getType()), prices),
                TcoCalculator.monthlyNoCache(run.simulation(), params, prices),
                run.simulation().consistency().avgStalenessMin());
    }

    /** Вектор полезностей альтернативы, прошедшей фильтр свежести. */
    private static Candidate toCandidate(Strategy strategy, Assessment assessment, double threshold) {
        SimulationResult sim = assessment.run().simulation();
        double uLat = ValueFunctions.latency(sim.performance().p95Ms());
        double uHit = ValueFunctions.hitRate(sim.performance().hitRate());
        double uTco = ValueFunctions.tco(assessment.tco().total(), assessment.tcoNoCache().total());
        double uStale = ValueFunctions.staleness(assessment.avgStalenessMin(), threshold);
        double uShare = ValueFunctions.staleShare(sim.consistency().staleShare());
        // Порядок листовых критериев: [u_lat, u_hit, u_tco, u_stale, u_share]
        double[] utility = {uLat, uHit, uTco, uStale, uShare};
        // Агрегаты аспектов для Парето: внутри аспекта веса делятся поровну (допущение AHP-иерархии)
        double[] aspectUtils = {(uLat + uHit) / 2.0, uTco, (uStale + uShare) / 2.0};
        return new Candidate(strategy, assessment, utility, aspectUtils);
    }

    /**
     * Матрицы полезностей допустимых альтернатив по сценариям плана нагрузки.
     * Альтернатива, исключённая фильтром свежести в сценарии, получает строку {@code null}
     * и в этом сценарии не участвует. Для единственной альтернативы план не строится.
     */
    private double[][][] scenarioUtilities(List<Candidate> accepted, LoadPattern pattern, SimParams simParams,
                                           double threshold, TcoPrices prices) {
        double[][] baseMatrix = accepted.stream().map(Candidate::utility).toArray(double[][]::new);
        if (accepted.size() < 2) {
            return new double[][][]{baseMatrix};
        }
        List<SimParams> plan = LoadScenarios.plan(pattern, simParams);
        double[][][] scenarios = new double[plan.size()][accepted.size()][];
        for (int s = 0; s < plan.size(); s++) {
            for (int i = 0; i < accepted.size(); i++) {
                Strategy strategy = accepted.get(i).strategy();
                Assessment assessment = assess(strategy, pattern, plan.get(s), prices);
                if (assessment.avgStalenessMin() <= threshold) {
                    scenarios[s][i] = toCandidate(strategy, assessment, threshold).utility();
                }
            }
        }
        return scenarios;
    }

    // ---- Сборка отчёта ----

    private EvaluationReport buildReport(LoadPattern pattern, SimParams simParams, TcoPrices prices,
                                         double threshold, AhpResult ahp, double[] leafWeights,
                                         List<Candidate> accepted, List<EvaluationReport.Rejected> rejected) {
        String recommended = null;
        double recommendedScore = 0.0;
        List<EvaluationReport.Ranked> rankedList = List.of();
        EvaluationReport.CrossValidation crossValidation = null;
        List<String> paretoSet = List.of();
        Map<String, Double> stability = Map.of();
        int scenarioCount = 1;

        if (!accepted.isEmpty()) {
            double[][] utilityMatrix = accepted.stream().map(Candidate::utility).toArray(double[][]::new);
            List<String> names = accepted.stream().map(Candidate::name).toList();

            double[] closeness = TopsisAggregator.closeness(utilityMatrix, leafWeights);
            double[] sums = WeightedSumAggregator.scores(utilityMatrix, leafWeights);

            // Стабильная сортировка по убыванию: равные оценки сохраняют порядок входа
            String[] topsisRanking = rankBy(names, closeness);
            String[] sumRanking = rankBy(names, sums);

            recommended = topsisRanking[0];
            recommendedScore = closeness[indexOf(names, recommended)];

            RankingAgreement.Agreement agreement = RankingAgreement.compare(topsisRanking, sumRanking);
            crossValidation = new EvaluationReport.CrossValidation(
                    List.of(sumRanking), agreement.top1Match(), agreement.kendallTau(), agreement.verdict());

            Set<String> pareto = ParetoAnalyzer.nonDominated(accepted.stream()
                    .collect(Collectors.toMap(Candidate::name, Candidate::aspectUtils, (a, b) -> a, LinkedHashMap::new)));
            paretoSet = List.copyOf(pareto);

            // Устойчивость (§2.3): совместное варьирование весов критериев и параметров нагрузки
            double[][][] scenarios = scenarioUtilities(accepted, pattern, simParams, threshold, prices);
            scenarioCount = scenarios.length;
            MonteCarloStability.StabilityResult stabilityResult = MonteCarloStability.analyze(
                    scenarios, names, leafWeights, MonteCarloStability.DEFAULT_ITERATIONS,
                    simParams.seedOr() + 3);
            stability = stabilityResult.topsisTop1Share();

            rankedList = new ArrayList<>();
            for (String name : topsisRanking) {
                int idx = indexOf(names, name);
                rankedList.add(new EvaluationReport.Ranked(
                        name, closeness[idx], sums[idx], pareto.contains(name)));
            }
        }

        Map<String, EvaluationReport.CriterionValues> criteriaMatrix = new LinkedHashMap<>();
        Map<String, EvaluationReport.RawMetrics> rawMetrics = new LinkedHashMap<>();
        for (Candidate candidate : accepted) {
            double[] u = candidate.utility();
            criteriaMatrix.put(candidate.name(),
                    new EvaluationReport.CriterionValues(u[0], u[1], u[2], u[3], u[4]));
            rawMetrics.put(candidate.name(), buildRawMetrics(candidate));
        }

        return new EvaluationReport(
                recommended,
                recommendedScore,
                rankedList,
                crossValidation,
                paretoSet,
                stability,
                new EvaluationReport.StabilityInfo(MonteCarloStability.DEFAULT_ITERATIONS, scenarioCount,
                        MonteCarloStability.PERTURBATION, LoadScenarios.PERTURBATION),
                criteriaMatrix,
                rejected,
                buildAhpInfo(ahp, leafWeights),
                rawMetrics,
                buildScenarioInfo(pattern, simParams, threshold, prices)
        );
    }

    /**
     * Обновление последней оценки стратегий для панели «Обзор»: балл — коэффициент
     * близости TOPSIS, 0 — альтернатива исключена фильтром свежести.
     */
    private void applyScores(List<Strategy> ordered, EvaluationReport report) {
        Map<String, Double> scores = new HashMap<>();
        for (EvaluationReport.Ranked ranked : report.rankedList()) {
            scores.put(ranked.strategyName(), ranked.topsisScore());
        }
        for (Strategy strategy : ordered) {
            strategy.setEfficiencyScore(scores.getOrDefault(strategy.getName(), 0.0));
        }
        strategyRepository.saveAll(ordered);
    }

    private EvaluationReport.RawMetrics buildRawMetrics(Candidate candidate) {
        SimulationResult sim = candidate.assessment().run().simulation();
        SimulationResult.PerformanceStats perf = sim.performance();
        SimulationResult.EconomyStats econ = sim.economy();
        SimulationResult.ConsistencyStats cons = sim.consistency();
        return new EvaluationReport.RawMetrics(
                new EvaluationReport.PerformanceMetrics(
                        perf.p50Ms(), perf.p95Ms(), perf.p99Ms(), perf.avgResponseMs(),
                        perf.hitRate(), sim.evictions(),
                        sim.totalRequests(), sim.hits(), sim.misses(), sim.localHits()),
                new EvaluationReport.EconomyMetrics(
                        candidate.assessment().tco().total(), candidate.assessment().tcoNoCache().total(),
                        econ.memoryUsagePercent(), econ.serializationOps(), econ.networkBytes(),
                        candidate.assessment().tco()),
                new EvaluationReport.ConsistencyMetrics(
                        cons.staleResponses(), cons.staleShare(), cons.avgStalenessMin(),
                        cons.invalidationDelayMs())
        );
    }

    private EvaluationReport.AhpInfo buildAhpInfo(AhpResult ahp, double[] leafWeights) {
        return new EvaluationReport.AhpInfo(
                ahp.aspectWeights()[0], ahp.aspectWeights()[1], ahp.aspectWeights()[2],
                leafWeights[0], leafWeights[1], leafWeights[2], leafWeights[3], leafWeights[4],
                ahp.lambdaMax(), ahp.consistencyRatio(), ahp.isConsistent());
    }

    /** Эффективные условия прогона с фактически применёнными расценками TCO. */
    private static EvaluationReport.ScenarioInfo buildScenarioInfo(LoadPattern pattern, SimParams params,
                                                                   double threshold, TcoPrices prices) {
        return new EvaluationReport.ScenarioInfo(
                pattern,
                threshold,
                CacheSimulator.effectiveZipfS(pattern, params),
                CacheSimulator.effectiveWriteShare(pattern, params),
                params.requestCountOr(),
                params.objectCountOr(),
                params.assumedRpsOr(),
                params.objectSizeKbOr(),
                new TcoPrices(prices.memoryPriceOr(), prices.trafficPriceOr(),
                        prices.cpuPriceOr(), prices.opsCostOr())
        );
    }

    // ---- Валидация и загрузка ----

    /** Стратегии в порядке, заданном запросом. */
    private List<Strategy> loadStrategies(List<Long> strategyIds) {
        if (strategyIds == null || strategyIds.isEmpty()) {
            throw new IllegalArgumentException("Не выбрано ни одной стратегии для сравнения");
        }
        if (new HashSet<>(strategyIds).size() != strategyIds.size()) {
            throw new IllegalArgumentException("Стратегии не должны повторяться в списке сравнения");
        }
        Map<Long, Strategy> loaded = strategyRepository.findAllById(strategyIds).stream()
                .collect(Collectors.toMap(Strategy::getId, Function.identity()));
        List<Strategy> ordered = strategyIds.stream()
                .map(loaded::get)
                .filter(Objects::nonNull)
                .toList();
        if (ordered.isEmpty()) {
            throw new IllegalArgumentException("Выбранные стратегии не найдены");
        }
        return ordered;
    }

    /** Расценки TCO — конечные неотрицательные величины; {@code null} в компоненте означает значение по умолчанию. */
    private static void validatePrices(TcoPrices prices) {
        if (prices == null) {
            return;
        }
        boolean invalid = invalidPrice(prices.memoryPricePerGbMonth())
                || invalidPrice(prices.trafficPricePerGb())
                || invalidPrice(prices.cpuPricePerMillionOps())
                || invalidPrice(prices.opsCostPerNodeMonth());
        if (invalid) {
            throw new IllegalArgumentException("Расценки TCO должны быть конечными неотрицательными числами");
        }
    }

    private static boolean invalidPrice(Double value) {
        return value != null && (!Double.isFinite(value) || value < 0);
    }

    private static String[] rankBy(List<String> names, double[] scores) {
        Integer[] indices = new Integer[names.size()];
        for (int i = 0; i < indices.length; i++) {
            indices[i] = i;
        }
        Arrays.sort(indices, Comparator.comparingDouble((Integer i) -> scores[i]).reversed());
        String[] ranking = new String[names.size()];
        for (int i = 0; i < indices.length; i++) {
            ranking[i] = names.get(indices[i]);
        }
        return ranking;
    }

    private static int indexOf(List<String> names, String name) {
        for (int i = 0; i < names.size(); i++) {
            if (names.get(i).equals(name)) {
                return i;
            }
        }
        return -1;
    }
}
