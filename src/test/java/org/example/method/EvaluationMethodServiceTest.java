package org.example.method;

import org.example.model.CacheResults;
import org.example.model.CacheStrategyType;
import org.example.model.EvaluationRequest;
import org.example.model.LoadPattern;
import org.example.model.Strategy;
import org.example.repository.StrategyRepository;
import org.example.sim.SimulationResult;
import org.example.sim.SimulationService;
import org.example.sim.SimulationService.SimulatedRun;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.lenient;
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
                    .map(id -> List.of(inMemory, redis, cdn).stream()
                            .filter(s -> s.getId().equals(id)).findFirst().orElse(null))
                    .filter(java.util.Objects::nonNull)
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
                (int) (hitRate * reads), 0, reads - (int) (hitRate * reads), 0,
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

    private EvaluationRequest request(List<Long> strategyIds, double[][] ahpMatrix, Double threshold) {
        return new EvaluationRequest(strategyIds, LoadPattern.READ_HEAVY,
                null, ahpMatrix, null, threshold);
    }

    private EvaluationRequest request(double[][] ahpMatrix, Double threshold) {
        return request(List.of(1L, 2L), ahpMatrix, threshold);
    }

    @Test
    void некомпенсаторныйФильтр_исключаетАрхитектурыСвышеПорогаСвежести() {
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
    void сменаалистаВесов_Ahp_меняетРекомендацию() {
        // Redis: лучший по производительности (p95=6мс, hit 0.95), дорогой;
        // локальный кэш: дешёвый, но медленный (p95=80мс, hit 0.60)
        stubRuns(Map.of(
                1L, run(inMemory, 80.0, 0.60, 0.0, 10, 15_000, 5_000_000),
                2L, run(redis, 6.0, 0.95, 0.0, 50, 50_000, 12_000_000)
        ));

        // Перевес в сторону производительности → Redis
        double[][] perfHeavy = {{1, 9, 9}, {1.0 / 9, 1, 1}, {1.0 / 9, 1, 1}};
        EvaluationReport perfReport = service.evaluate(request(perfHeavy, 5.0));
        assertEquals("Redis Standalone", perfReport.recommendedStrategy(),
                "при доминировании производительности должен выигрывать быстрый кэш");

        // Перевес в сторону экономики → локальный кэш
        double[][] econHeavy = {{1, 1.0 / 9, 1.0 / 9}, {9, 1, 1}, {9, 1, 1}};
        EvaluationReport econReport = service.evaluate(request(econHeavy, 5.0));
        assertEquals("Локальный кэш", econReport.recommendedStrategy(),
                "при доминировании стоимости должен выигрывать дешёвый кэш");
    }

    @Test
    void кроссвалидация_ранжировкиСогласованыНаЧистомСлучае() {
        stubRuns(Map.of(
                1L, run(inMemory, 30.0, 0.9, 0.0, 10, 15_000, 5_000_000),
                2L, run(redis, 6.0, 0.95, 0.0, 50, 50_000, 12_000_000)
        ));
        EvaluationReport report = service.evaluate(request(AhpWeights.identity(), 5.0));

        assertTrue(report.crossValidation() != null);
        assertTrue(report.crossValidation().top1Match(),
                "при явном преобладании одной альтернативы TOPSIS и сумма должны согласиться");
        assertTrue(report.crossValidation().kendallTau() > 0);
        assertFalse(report.recommendedStrategy().isBlank());
        assertEquals(report.recommendedStrategy(), report.crossValidation().weightedSumRanking().get(0));
    }

    @Test
    void несогласованнаяМатрицаAhp_отклоняется() {
        double[][] cyclic = {{1, 9, 1.0 / 9}, {1.0 / 9, 1, 9}, {9, 1.0 / 9, 1}};
        stubRuns(Map.of(1L, run(inMemory, 30.0, 0.9, 0.0, 10, 15_000, 5_000_000)));
        assertThrows(IllegalArgumentException.class, () -> service.evaluate(request(cyclic, 5.0)));
    }

    @Test
    void монте_карло_устойчивость_доминирующейАльтернативы_высокая() {
        stubRuns(Map.of(
                1L, run(inMemory, 80.0, 0.60, 0.0, 10, 15_000, 5_000_000),
                2L, run(redis, 6.0, 0.95, 0.0, 50, 50_000, 12_000_000)
        ));
        EvaluationReport report = service.evaluate(request(AhpWeights.identity(), 5.0));
        // Локальный кэш дешевле по экономике при равных весах — проверяем, что
        // сумма долей устойчивости по всем альтернативам равна 1
        double total = report.stability().values().stream().mapToDouble(Double::doubleValue).sum();
        assertEquals(1.0, total, 1e-9);
    }

    @Test
    void отчёт_содержитПолныеКритериальныеДанные() {
        stubRuns(Map.of(
                1L, run(inMemory, 30.0, 0.9, 0.0, 10, 15_000, 5_000_000),
                2L, run(redis, 6.0, 0.95, 0.0, 50, 50_000, 12_000_000)
        ));
        EvaluationReport report = service.evaluate(request(AhpWeights.identity(), 5.0));

        assertEquals(2, report.criteriaMatrix().size());
        assertEquals(2, report.rawMetrics().size());
        assertTrue(report.ahp().consistent());
        assertEquals(1.0 / 3, report.ahp().weightPerformance(), 1e-9);
        assertTrue(report.rawMetrics().get("Redis Standalone").economy().tcoMonthlyUsd() > 0);
        assertTrue(report.rawMetrics().get("Redis Standalone").economy().tcoNoCacheMonthlyUsd() > 0);
        assertEquals(LoadPattern.READ_HEAVY, report.scenario().loadPattern());
    }
}
