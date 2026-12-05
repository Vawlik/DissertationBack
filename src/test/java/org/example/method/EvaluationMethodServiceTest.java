package org.example.method;

import org.example.model.CacheResults;
import org.example.model.CacheStrategyType;
import org.example.model.EvaluationRequest;
import org.example.model.LoadPattern;
import org.example.model.Strategy;
import org.example.model.TcoPrices;
import org.example.repository.StrategyRepository;
import org.example.sim.SimParams;
import org.example.sim.SimulationResult;
import org.example.sim.SimulationService;
import org.example.sim.SimulationService.SimulatedRun;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Сквозные сценарии многокритериального метода на управляемых входных данных
 * (симулятор изолирован моком — его поведение проверено отдельно).
 */
class EvaluationMethodServiceTest {

    private StrategyRepository strategyRepository;
    private SimulationService simulationService;
    private EvaluationMethodService service;

    private final Strategy inMemory = Strategy.builder()
            .id(1L).name("Локальный кэш").type(CacheStrategyType.IN_MEMORY).build();
    private final Strategy redis = Strategy.builder()
            .id(2L).name("Redis Standalone").type(CacheStrategyType.REDIS_STANDALONE).build();
    private final Strategy cdn = Strategy.builder()
            .id(3L).name("CDN Edge").type(CacheStrategyType.CDN_EDGE).build();

    @BeforeEach
    void setUp() {
        strategyRepository = Mockito.mock(StrategyRepository.class);
        simulationService = Mockito.mock(SimulationService.class);
        lenient().when(strategyRepository.findAllById(anyList())).thenAnswer(inv -> {
            List<Long> ids = inv.getArgument(0);
            return ids.stream()
                    .map(id -> Stream.of(inMemory, redis, cdn)
                            .filter(s -> s.getId().equals(id)).findFirst().orElse(null))
                    .filter(Objects::nonNull)
                    .collect(Collectors.toList());
        });
        lenient().when(strategyRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        service = new EvaluationMethodService(strategyRepository, simulationService);
    }

    /** Управляемый прогон симуляции: задаём ключевые метрики напрямую. */
    private SimulatedRun run(Strategy strategy, double p95Ms, double hitRate,
                             double avgStalenessMin, double memoryMb,
                             long serializationOps, long networkBytes) {
        int totalRequests = 50_000;
        int reads = (int) (totalRequests * 0.9);
        CacheResults entity = CacheResults.builder()
                .strategy(strategy)
                .p95Latency(p95Ms)
                .hitRate(hitRate)
                .avgStalenessMin(avgStalenessMin)
                .build();
        SimulationResult sim = new SimulationResult(
                totalRequests, reads, totalRequests - reads,
                (int) (hitRate * reads), 0, reads - (int) (hitRate * reads), 0, 0,
                new SimulationResult.PerformanceStats(p95Ms / 2, p95Ms, p95Ms * 1.05, p95Ms * 0.6, hitRate, 200.0),
                new SimulationResult.EconomyStats(memoryMb, 10.0, serializationOps, networkBytes),
                new SimulationResult.ConsistencyStats(0, 0.0, avgStalenessMin, 0.0)
        );
        return new SimulatedRun(entity, sim);
    }

    private void stubRuns(Map<Long, SimulatedRun> runs) {
        when(simulationService.simulateForStrategy(any(), any(), any()))
                .thenAnswer(inv -> runs.get(((Strategy) inv.getArgument(0)).getId()));
    }

    private EvaluationRequest request(List<Long> strategyIds, double[][] ahpMatrix,
                                      Double threshold, TcoPrices tcoPrices) {
        return new EvaluationRequest(strategyIds, LoadPattern.READ_HEAVY,
                null, ahpMatrix, tcoPrices, threshold);
    }

    private EvaluationRequest request(List<Long> strategyIds, double[][] ahpMatrix, Double threshold) {
        return request(strategyIds, ahpMatrix, threshold, null);
    }

    private EvaluationRequest request(double[][] ahpMatrix) {
        return request(List.of(1L, 2L), ahpMatrix, 5.0);
    }

    @Test
    void nonCompensatoryFilterRejectsArchitecturesAboveStalenessThreshold() {
        stubRuns(Map.of(
                1L, run(inMemory, 30.0, 0.9, 0.0, 10, 15_000, 5_000_000),
                3L, run(cdn, 135.0, 0.95, 5.0, 1, 7_000, 11_000_000)
        ));

        EvaluationReport report = service.evaluate(
                request(List.of(1L, 3L), AhpWeights.identity(), 1.0));

        assertTrue(report.rejected().stream().anyMatch(r -> r.strategyName().equals("CDN Edge")),
                "CDN с устареванием 5 мин при пороге 1 мин должен быть исключён");
        assertFalse(report.rankedList().stream().anyMatch(r -> r.strategyName().equals("CDN Edge")));
        assertEquals("Локальный кэш", report.recommendedStrategy());
    }

    @Test
    void changeOfAhpWeightsChangesRecommendation() {
        // Redis: лучший по производительности (p95=6мс, hit 0.95), дорогой;
        // локальный кэш: дешёвый, но медленный (p95=80мс, hit 0.60)
        stubRuns(Map.of(
                1L, run(inMemory, 80.0, 0.60, 0.0, 10, 15_000, 5_000_000),
                2L, run(redis, 6.0, 0.95, 0.0, 50, 50_000, 12_000_000)
        ));

        // Перевес в сторону производительности → Redis
        double[][] perfHeavy = {{1, 9, 9}, {1.0 / 9, 1, 1}, {1.0 / 9, 1, 1}};
        EvaluationReport perfReport = service.evaluate(request(perfHeavy));
        assertEquals("Redis Standalone", perfReport.recommendedStrategy(),
                "при доминировании производительности должен выигрывать быстрый кэш");

        // Перевес в сторону экономики → локальный кэш
        double[][] econHeavy = {{1, 1.0 / 9, 1.0 / 9}, {9, 1, 1}, {9, 1, 1}};
        EvaluationReport econReport = service.evaluate(request(econHeavy));
        assertEquals("Локальный кэш", econReport.recommendedStrategy(),
                "при доминировании стоимости должен выигрывать дешёвый кэш");
    }

    @Test
    void crossValidationRankingsAgreeOnClearCase() {
        stubRuns(Map.of(
                1L, run(inMemory, 30.0, 0.9, 0.0, 10, 15_000, 5_000_000),
                2L, run(redis, 6.0, 0.95, 0.0, 50, 50_000, 12_000_000)
        ));
        EvaluationReport report = service.evaluate(request(AhpWeights.identity()));

        assertNotNull(report.crossValidation());
        assertTrue(report.crossValidation().top1Match(),
                "при явном преобладании одной альтернативы TOPSIS и сумма должны согласиться");
        assertTrue(report.crossValidation().kendallTau() > 0);
        assertFalse(report.recommendedStrategy().isBlank());
        assertEquals(report.recommendedStrategy(), report.crossValidation().weightedSumRanking().getFirst());
    }

    @Test
    void inconsistentAhpMatrixIsRejected() {
        double[][] cyclic = {{1, 9, 1.0 / 9}, {1.0 / 9, 1, 9}, {9, 1.0 / 9, 1}};
        stubRuns(Map.of(1L, run(inMemory, 30.0, 0.9, 0.0, 10, 15_000, 5_000_000)));
        assertThrows(IllegalArgumentException.class, () -> service.evaluate(request(cyclic)));
    }

    @Test
    void monteCarloStabilitySharesSumToOne() {
        stubRuns(Map.of(
                1L, run(inMemory, 80.0, 0.60, 0.0, 10, 15_000, 5_000_000),
                2L, run(redis, 6.0, 0.95, 0.0, 50, 50_000, 12_000_000)
        ));
        EvaluationReport report = service.evaluate(request(AhpWeights.identity()));
        // В каждом прогоне Монте-Карло побеждает ровно одна альтернатива, поэтому сумма
        // долей победителей по всем альтернативам равна 1 (полное разбиение прогонов)
        double total = report.stability().values().stream().mapToDouble(Double::doubleValue).sum();
        assertEquals(1.0, total, 1e-9);
    }

    // ---- Устойчивость: совместное варьирование весов и параметров нагрузки ----

    @Test
    void stabilityAnalysisRunsEveryLoadScenarioOfThePlan() {
        stubRuns(Map.of(
                1L, run(inMemory, 80.0, 0.60, 0.0, 10, 15_000, 5_000_000),
                2L, run(redis, 6.0, 0.95, 0.0, 50, 50_000, 12_000_000)
        ));
        EvaluationReport report = service.evaluate(request(AhpWeights.identity()));

        assertEquals(MonteCarloStability.DEFAULT_ITERATIONS, report.stabilityInfo().iterations());
        assertEquals(LoadScenarios.SCENARIO_COUNT, report.stabilityInfo().scenarioCount(),
                "две допустимые альтернативы → полный план сценариев");
        assertEquals(MonteCarloStability.PERTURBATION, report.stabilityInfo().weightPerturbation());
        assertEquals(LoadScenarios.PERTURBATION, report.stabilityInfo().loadPerturbation());

        // Базовый прогон каждой альтернативы + все сценарии плана
        ArgumentCaptor<SimParams> params = ArgumentCaptor.forClass(SimParams.class);
        verify(simulationService, times(2 + 2 * LoadScenarios.SCENARIO_COUNT))
                .simulateForStrategy(any(), any(), params.capture());
        Set<Double> rpsLevels = new HashSet<>();
        Set<Double> zipfLevels = new HashSet<>();
        Set<Double> writeLevels = new HashSet<>();
        for (SimParams p : params.getAllValues()) {
            if (p.assumedRps() != null) {
                rpsLevels.add(p.assumedRps());
                zipfLevels.add(p.zipfS());
                writeLevels.add(p.writeShare());
            }
        }
        // Параметры потока профиля READ_HEAVY (s = 0.8, записи 10%, 200 RPS) принимают
        // по три уровня вокруг номинала
        assertEquals(3, rpsLevels.size());
        assertTrue(rpsLevels.contains(200.0));
        assertEquals(3, zipfLevels.size());
        assertTrue(zipfLevels.contains(0.8));
        assertEquals(3, writeLevels.size());
        assertTrue(writeLevels.contains(0.10));
    }

    @Test
    void singleAlternativeSkipsLoadPlan() {
        stubRuns(Map.of(1L, run(inMemory, 30.0, 0.9, 0.0, 10, 15_000, 5_000_000)));
        EvaluationReport report = service.evaluate(request(List.of(1L), AhpWeights.identity(), 5.0));

        assertEquals(1, report.stabilityInfo().scenarioCount(), "единственной альтернативе план не нужен");
        assertEquals(1.0, report.stability().get("Локальный кэш"), 1e-9);
        verify(simulationService, times(1)).simulateForStrategy(any(), any(), any());
    }

    // ---- Баллы «Обзора»: сопоставимы только внутри одного запуска ----

    @Test
    void partialComparisonLeavesEfficiencyScoresUntouched() {
        inMemory.setEfficiencyScore(0.5);
        redis.setEfficiencyScore(0.4);
        cdn.setEfficiencyScore(0.9);
        when(strategyRepository.count()).thenReturn(3L);
        stubRuns(Map.of(
                1L, run(inMemory, 30.0, 0.9, 0.0, 10, 15_000, 5_000_000),
                3L, run(cdn, 135.0, 0.95, 5.0, 1, 7_000, 11_000_000)
        ));

        // Сравнение 2 из 3 стратегий, одна исключена фильтром, — баллы не трогаются:
        // иначе они относились бы к разным запускам метода
        service.evaluate(request(List.of(1L, 3L), AhpWeights.identity(), 1.0));

        verify(strategyRepository, never()).save(any());
        verify(strategyRepository, never()).saveAll(anyList());
        assertEquals(0.5, inMemory.getEfficiencyScore().doubleValue());
        assertEquals(0.4, redis.getEfficiencyScore().doubleValue());
        assertEquals(0.9, cdn.getEfficiencyScore().doubleValue());
    }

    @Test
    void fullComparisonUpdatesScoresOfEveryStrategyWithinSingleRun() {
        inMemory.setEfficiencyScore(0.11);
        redis.setEfficiencyScore(0.11);
        when(strategyRepository.count()).thenReturn(2L);
        stubRuns(Map.of(
                1L, run(inMemory, 30.0, 0.9, 0.0, 10, 15_000, 5_000_000),
                2L, run(redis, 6.0, 0.95, 0.0, 50, 50_000, 12_000_000)
        ));

        EvaluationReport report = service.evaluate(request(AhpWeights.identity()));

        assertEquals(report.rankedList().get(0).topsisScore(), inMemory.getEfficiencyScore().doubleValue(), 1e-12);
        assertEquals(report.rankedList().get(1).topsisScore(), redis.getEfficiencyScore().doubleValue(), 1e-12);
        verify(strategyRepository).saveAll(List.of(inMemory, redis));
    }

    @Test
    void strategyRejectedInFullComparisonGetsZeroScore() {
        inMemory.setEfficiencyScore(0.11);
        cdn.setEfficiencyScore(0.99);
        when(strategyRepository.count()).thenReturn(2L);
        stubRuns(Map.of(
                1L, run(inMemory, 30.0, 0.9, 0.0, 10, 15_000, 5_000_000),
                3L, run(cdn, 135.0, 0.95, 5.0, 1, 7_000, 11_000_000)
        ));

        EvaluationReport report = service.evaluate(request(List.of(1L, 3L), AhpWeights.identity(), 1.0));

        assertEquals(0.0, cdn.getEfficiencyScore().doubleValue(), "исключённая фильтром альтернатива — балл 0");
        assertEquals(report.recommendedScore(), inMemory.getEfficiencyScore().doubleValue(), 1e-12);
    }

    // ---- Расценки TCO и валидация запроса ----

    @Test
    void customTcoPricesAreAppliedAndEchoedInScenario() {
        stubRuns(Map.of(2L, run(redis, 6.0, 0.95, 0.0, 50, 50_000, 12_000_000)));
        EvaluationReport withDefaults = service.evaluate(request(List.of(2L), AhpWeights.identity(), 5.0));
        EvaluationReport withExpensiveCpu = service.evaluate(request(List.of(2L), AhpWeights.identity(), 5.0,
                new TcoPrices(null, null, 20.0, null)));

        double defaultTco = withDefaults.rawMetrics().get("Redis Standalone").economy().tcoMonthlyUsd();
        double customTco = withExpensiveCpu.rawMetrics().get("Redis Standalone").economy().tcoMonthlyUsd();
        assertTrue(customTco > defaultTco, "дорогая сериализация должна увеличивать C_cpu и TCO");
        assertEquals(TcoPrices.DEFAULT_CPU_PRICE, withDefaults.scenario().tcoPrices().cpuPriceOr(), 1e-12);
        assertEquals(20.0, withExpensiveCpu.scenario().tcoPrices().cpuPriceOr(), 1e-12);
    }

    @Test
    void negativeTcoPricesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> service.evaluate(
                request(List.of(1L), AhpWeights.identity(), 5.0, new TcoPrices(-1.0, null, null, null))));
    }

    @Test
    void duplicatedStrategyIdsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> service.evaluate(request(List.of(1L, 1L), AhpWeights.identity(), 5.0)));
    }

    @Test
    void reportContainsFullCriteriaData() {
        stubRuns(Map.of(
                1L, run(inMemory, 30.0, 0.9, 0.0, 10, 15_000, 5_000_000),
                2L, run(redis, 6.0, 0.95, 0.0, 50, 50_000, 12_000_000)
        ));
        EvaluationReport report = service.evaluate(request(AhpWeights.identity()));

        assertEquals(2, report.criteriaMatrix().size());
        assertEquals(2, report.rawMetrics().size());
        assertTrue(report.ahp().consistent());
        assertEquals(1.0 / 3, report.ahp().weightPerformance(), 1e-9);
        assertTrue(report.rawMetrics().get("Redis Standalone").economy().tcoMonthlyUsd() > 0);
        assertTrue(report.rawMetrics().get("Redis Standalone").economy().tcoNoCacheMonthlyUsd() > 0);
        assertEquals(LoadPattern.READ_HEAVY, report.scenario().loadPattern());
    }
}
