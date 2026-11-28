package org.example.method;

import lombok.RequiredArgsConstructor;
import org.example.method.AhpWeights.AhpResult;
import org.example.model.CacheResults;
import org.example.model.EvaluationRequest;
import org.example.model.LoadPattern;
import org.example.model.Strategy;
import org.example.model.TcoPrices;
import org.example.repository.StrategyRepository;
import org.example.sim.CacheSimulator;
import org.example.sim.SimParams;
import org.example.sim.SimulationService;
import org.example.sim.SimulationService.SimulatedRun;
import org.example.sim.SimulationResult;
import org.example.sim.StrategySimProfile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Оркестратор многокритериального метода оценки и выбора архитектуры кэширования
 * (предмет исследования). Конвейер:
 * <ol>
 *   <li>имитационное моделирование каждой альтернативы на профиле нагрузки (§2.2);</li>
 *   <li>калькуляция TCO из телеметрических счётчиков (2.3);</li>
 *   <li>приведение метрик к полезностям u_j(x) ∈ [0,1] (элемент MAUT, §2.1);</li>
 *   <li>некомпенсаторный фильтр свежести: альтернативы выше бизнес-порога исключаются (§2.3);</li>
 *   <li>веса критериев по AHP с контролем согласованности CR &lt; 0.1 (§2.1);</li>
 *   <li>скаляризация TOPSIS — основной агрегатор, взвешенная сумма (2.1) —
 *       перекрёстная проверка;</li>
 *   <li>множество Парето-оптимальных конфигураций и анализ устойчивости
 *       Монте-Карло (§2.3).</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
public class EvaluationMethodService {

    public static final double DEFAULT_MAX_STALENESS_MIN = 5.0;

    private final StrategyRepository strategyRepository;
    private final SimulationService simulationService;

    /** Внутреннее представление допустимой (не отклонённой фильтром) альтернативы. */
    private record Candidate(
            Strategy strategy,
            double[] utility,      // [u_lat, u_hit, u_tco, u_stale]
            double[] aspectUtils,  // [U_perf, U_econ, U_cons]
            CacheResults entity,
            SimulationResult sim,
            TcoCalculator.TcoBreakdown tco,
            TcoCalculator.TcoBreakdown tcoNoCache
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
        if (request.strategyIds() == null || request.strategyIds().isEmpty()) {
            throw new IllegalArgumentException("Не выбрано ни одной стратегии для сравнения");
        }
        double threshold = request.maxAllowedStalenessMin() != null && request.maxAllowedStalenessMin() > 0
                ? request.maxAllowedStalenessMin() : DEFAULT_MAX_STALENESS_MIN;
        TcoPrices prices = request.tcoPrices() != null ? request.tcoPrices() : TcoPrices.defaults();
        SimParams simParams = request.simParams() != null ? request.simParams()
                : new SimParams(null, null, null, null, null, null, null);

        // ---- AHP: веса аспектов из парных сравнений (CR-контроль внутри) ----
        double[][] ahpMatrix = request.ahpMatrix() != null ? request.ahpMatrix() : AhpWeights.identity();
        AhpResult ahp = AhpWeights.compute(ahpMatrix);
        double[] leafWeights = AhpWeights.leafWeights(ahp.aspectWeights());

        // ---- Стратегии в порядке, заданном запросом ----
        Map<Long, Strategy> loaded = strategyRepository.findAllById(request.strategyIds()).stream()
                .collect(Collectors.toMap(Strategy::getId, Function.identity()));
        List<Strategy> ordered = request.strategyIds().stream()
                .map(loaded::get)
                .filter(java.util.Objects::nonNull)
                .toList();
        if (ordered.isEmpty()) {
            throw new IllegalArgumentException("Выбранные стратегии не найдены");
        }

        // ---- Симуляция, TCO, матрица полезностей, фильтр свежести ----
        List<Candidate> accepted = new ArrayList<>();
        List<EvaluationReport.Rejected> rejected = new ArrayList<>();
        for (Strategy strategy : ordered) {
            SimulatedRun run = simulationService.simulateForStrategy(
                    strategy, request.loadPattern(), simParams);
            StrategySimProfile profile = StrategySimProfile.forType(strategy.getType());
            TcoCalculator.TcoBreakdown tco = TcoCalculator.monthly(
                    run.simulation(), simParams, profile, prices);
            TcoCalculator.TcoBreakdown tcoNoCache = TcoCalculator.monthlyNoCache(
                    run.simulation(), simParams, prices);

            double avgStaleness = run.simulation().consistency().avgStalenessMin();
            if (avgStaleness > threshold) {
                // Некомпенсаторное исключение (§2.3): свежесть не компенсируется
                // производительностью или экономикой
                rejected.add(new EvaluationReport.Rejected(
                        strategy.getName(), avgStaleness, threshold,
                        String.format("Среднее устаревание %.2f мин превышает бизнес-порог %.2f мин",
                                avgStaleness, threshold)));
                strategy.setEfficiencyScore(0.0);
                strategyRepository.save(strategy);
                continue;
            }

            double uLat = ValueFunctions.latency(run.entity().getP95Latency());
            double uHit = ValueFunctions.hitRate(run.entity().getHitRate());
            double uTco = ValueFunctions.tco(tco.total(), tcoNoCache.total());
            double uStale = ValueFunctions.staleness(avgStaleness, threshold);
            double uShare = ValueFunctions.staleShare(run.simulation().consistency().staleShare());
            // Порядок листовых критериев: [u_lat, u_hit, u_tco, u_stale, u_share]
            double[] utility = {uLat, uHit, uTco, uStale, uShare};
            // Агрегаты аспектов для Парето: внутри аспекта веса делятся поровну (допущение AHP-иерархии)
            double[] aspectUtils = {(uLat + uHit) / 2.0, uTco, (uStale + uShare) / 2.0};
            accepted.add(new Candidate(strategy, utility, aspectUtils,
                    run.entity(), run.simulation(), tco, tcoNoCache));
        }

        return buildReport(request, threshold, ahp, leafWeights, accepted, rejected);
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

    // ---- Сборка отчёта ----

    private EvaluationReport buildReport(EvaluationRequest request, double threshold, AhpResult ahp,
                                         double[] leafWeights, List<Candidate> accepted,
                                         List<EvaluationReport.Rejected> rejected) {
        String[] topsisRanking = new String[0];
        String recommended = null;
        double recommendedScore = 0.0;
        List<EvaluationReport.Ranked> rankedList = List.of();
        EvaluationReport.CrossValidation crossValidation = null;
        List<String> paretoSet = List.of();
        Map<String, Double> stability = Map.of();

        if (!accepted.isEmpty()) {
            double[][] utilityMatrix = accepted.stream().map(Candidate::utility).toArray(double[][]::new);
            List<String> names = accepted.stream().map(Candidate::name).toList();

            double[] closeness = TopsisAggregator.closeness(utilityMatrix, leafWeights);
            double[] sums = WeightedSumAggregator.scores(utilityMatrix, leafWeights);

            // Стабильная сортировка по убыванию: равные оценки сохраняют порядок входа
            topsisRanking = rankBy(names, closeness);
            String[] sumRanking = rankBy(names, sums);

            recommended = topsisRanking[0];
            recommendedScore = closeness[indexOf(names, recommended)];

            RankingAgreement.Agreement agreement = RankingAgreement.compare(topsisRanking, sumRanking);
            crossValidation = new EvaluationReport.CrossValidation(
                    List.of(sumRanking), agreement.top1Match(), agreement.kendallTau(), agreement.verdict());

            Set<String> pareto = ParetoAnalyzer.nonDominated(accepted.stream()
                    .collect(Collectors.toMap(Candidate::name, Candidate::aspectUtils, (a, b) -> a, LinkedHashMap::new)));
            paretoSet = List.copyOf(pareto);

            MonteCarloStability.StabilityResult stabilityResult = MonteCarloStability.analyze(
                    utilityMatrix, names, leafWeights, MonteCarloStability.DEFAULT_ITERATIONS,
                    (request.simParams() != null ? request.simParams().seedOr() : 0L) + 3);
            stability = stabilityResult.topsisTop1Share();

            rankedList = new ArrayList<>();
            for (String name : topsisRanking) {
                int idx = indexOf(names, name);
                rankedList.add(new EvaluationReport.Ranked(
                        name, closeness[idx], sums[idx], pareto.contains(name)));
            }
        }

        // Обновление последней оценки стратегии (для панели «Обзор»)
        for (Candidate candidate : accepted) {
            candidate.strategy().setEfficiencyScore(
                    rankedList.stream()
                            .filter(r -> r.strategyName().equals(candidate.name()))
                            .findFirst()
                            .map(EvaluationReport.Ranked::topsisScore)
                            .orElse(0.0));
            strategyRepository.save(candidate.strategy());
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
                criteriaMatrix,
                rejected,
                buildAhpInfo(ahp, leafWeights),
                rawMetrics,
                buildScenarioInfo(request, threshold)
        );
    }

    private EvaluationReport.RawMetrics buildRawMetrics(Candidate candidate) {
        SimulationResult.PerformanceStats perf = candidate.sim().performance();
        SimulationResult.EconomyStats econ = candidate.sim().economy();
        SimulationResult.ConsistencyStats cons = candidate.sim().consistency();
        return new EvaluationReport.RawMetrics(
                new EvaluationReport.PerformanceMetrics(
                        perf.p50Ms(), perf.p95Ms(), perf.p99Ms(), perf.avgResponseMs(),
                        perf.hitRate(), candidate.sim().evictions(),
                        candidate.sim().totalRequests(), candidate.sim().hits(), candidate.sim().misses()),
                new EvaluationReport.EconomyMetrics(
                        candidate.tco().total(), candidate.tcoNoCache().total(),
                        econ.memoryUsagePercent(), econ.serializationOps(), econ.networkBytes(),
                        candidate.tco()),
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

    private EvaluationReport.ScenarioInfo buildScenarioInfo(EvaluationRequest request, double threshold) {
        var params = request.simParams();
        return new EvaluationReport.ScenarioInfo(
                request.loadPattern(),
                threshold,
                CacheSimulator.effectiveZipfS(request.loadPattern(), params),
                CacheSimulator.effectiveWriteShare(request.loadPattern(), params),
                params != null ? params.requestCountOr() : 0,
                params != null ? params.objectCountOr() : 0,
                params != null ? params.assumedRpsOr() : 0,
                params != null ? params.objectSizeKbOr() : 0
        );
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
