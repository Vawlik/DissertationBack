package org.example.sim;

import lombok.RequiredArgsConstructor;
import org.example.model.CacheResults;
import org.example.model.CacheStrategyType;
import org.example.model.LoadPattern;
import org.example.model.Strategy;
import org.example.repository.CacheResultsRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;

/**
 * Оркестратор имитационного моделирования (§2.2).
 * Результаты прогона сохраняются в БД и переиспользуются по сигнатуре
 * (архетип стратегии + профиль нагрузки + эффективные параметры модели).
 * Это обеспечивает заявленное в §2.3 требование: «многократное повторение
 * процедуры оценки при варьировании входных параметров» без повторного
 * выполнения симуляции при неизменных условиях.
 */
@Service
@RequiredArgsConstructor
public class SimulationService {

    private final CacheResultsRepository cacheResultsRepository;

    /**
     * Результат прогона: сущность для БД + результат симуляции в памяти
     * (последний используется калькуляцией TCO и построением матрицы полезностей).
     */
    public record SimulatedRun(CacheResults entity, SimulationResult simulation) {
    }

    @Transactional
    public SimulatedRun simulateForStrategy(Strategy strategy, LoadPattern pattern, SimParams requestParams) {
        SimParams params = requestParams != null ? requestParams : SimParams.defaults();
        String signature = signature(strategy.getType(), pattern, params);

        return cacheResultsRepository
                .findFirstByStrategyIdAndLoadPatternAndSimSignatureOrderByIdDesc(
                        strategy.getId(), pattern, signature)
                .map(entity -> new SimulatedRun(entity, fromEntity(entity, strategy.getType())))
                .orElseGet(() -> runAndStore(strategy, pattern, params, signature));
    }

    /** Восстановление агрегатов из сохранённой сущности (переиспользование результата). */
    private SimulationResult fromEntity(CacheResults e, CacheStrategyType type) {
        int total = e.getTotalRequests() != null ? e.getTotalRequests() : 0;
        int cleanHits = e.getHits() != null ? e.getHits() : 0;
        int misses = e.getMisses() != null ? e.getMisses() : 0;
        int stale = e.getStaleResponses() != null ? e.getStaleResponses() : 0;
        int reads = cleanHits + stale + misses;
        // Прогоны, сохранённые до появления счётчика: для одноуровневого локального кэша каждое
        // обслуженное чтение по определению было локальным, для остальных — ни одного
        int localHits = e.getLocalHits() != null ? e.getLocalHits()
                : (StrategySimProfile.forType(type).isLocal() ? cleanHits + stale : 0);
        return new SimulationResult(
                total, reads,
                total - reads,
                cleanHits, stale, misses,
                localHits,
                e.getEvictions() != null ? e.getEvictions() : 0,
                new SimulationResult.PerformanceStats(
                        orZero(e.getP50Latency()), orZero(e.getP95Latency()), orZero(e.getP99Latency()),
                        orZero(e.getPerceivedAvgLatency()), orZero(e.getHitRate()), orZero(e.getThroughputRps())),
                new SimulationResult.EconomyStats(
                        orZero(e.getMemoryUsedMb()), orZero(e.getMemoryUsagePercent()),
                        e.getSerializationOps() != null ? e.getSerializationOps() : 0L,
                        e.getNetworkBytes() != null ? e.getNetworkBytes() : 0L),
                new SimulationResult.ConsistencyStats(
                        stale, reads == 0 ? 0.0 : (double) stale / reads,
                        orZero(e.getAvgStalenessMin()), orZero(e.getInvalidationDelayMs()))
        );
    }

    private static double orZero(Double v) {
        return v != null ? v : 0.0;
    }

    private SimulatedRun runAndStore(Strategy strategy, LoadPattern pattern, SimParams params, String signature) {
        SimulationResult result = new CacheSimulator(strategy.getType(), pattern, params).run();
        LocalDateTime now = LocalDateTime.now();

        SimulationResult.PerformanceStats perf = result.performance();
        SimulationResult.EconomyStats econ = result.economy();
        SimulationResult.ConsistencyStats cons = result.consistency();
        double missRate = result.readRequests() == 0
                ? 0.0 : (double) result.misses() / result.readRequests();

        CacheResults entity = CacheResults.builder()
                .strategy(strategy)
                .loadPattern(pattern)
                .testStarted(now)
                .testEnded(now)
                // базовые метрики (совместимость с существующими представлениями)
                .hitRate(perf.hitRate())
                .missRate(missRate)
                .avgLatency(perf.avgResponseMs())
                .evictions(result.evictions())
                .memoryUsagePercent(econ.memoryUsagePercent())
                // перцентильные метрики и хвостовые задержки (§2.2)
                .p50Latency(perf.p50Ms())
                .p95Latency(perf.p95Ms())
                .p99Latency(perf.p99Ms())
                .throughputRps(perf.throughputRps())
                .perceivedAvgLatency(perf.avgResponseMs())
                // счётчики потока
                .totalRequests(result.totalRequests())
                .hits(result.hits())
                .misses(result.misses())
                .localHits(result.localHits())
                // критерии согласованности (§1.2)
                .staleResponses(result.consistency().staleResponses())
                .avgStalenessMin(cons.avgStalenessMin())
                .invalidationDelayMs(cons.invalidationDelayMs())
                // сырые телеметрические счётчики для TCO (2.3)
                .memoryUsedMb(econ.peakMemoryUsedMb())
                .serializationOps(econ.serializationOps())
                .networkBytes(econ.networkBytes())
                .simSignature(signature)
                .build();

        return new SimulatedRun(cacheResultsRepository.save(entity), result);
    }

    /**
     * Сигнатура прогона: SHA-256 от канонического представления эффективных
     * параметров (дефолты разрешены до хеширования, чтобы одинаковые условия
     * давали одинаковую сигнатуру независимо от способа их задания).
     */
    private String signature(CacheStrategyType type, LoadPattern pattern, SimParams params) {
        String effective = String.join("|",
                type.name(),
                pattern.name(),
                Double.toString(CacheSimulator.effectiveZipfS(pattern, params)),
                Double.toString(CacheSimulator.effectiveWriteShare(pattern, params)),
                Integer.toString(params.objectCountOr()),
                Integer.toString(params.requestCountOr()),
                Double.toString(params.assumedRpsOr()),
                Double.toString(params.objectSizeKbOr()),
                Long.toString(params.seedOr()));
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(effective.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 гарантированно присутствует в JDK; недостижимо
            throw new IllegalStateException(e);
        }
    }
}
