package org.example.sim;

import java.util.Arrays;

/**
 * Результат имитационного моделирования одного прогона.
 * Метрики структурированы по трём аспектам критериев из §1.2 магистерской:
 * производительность, экономическая эффективность, согласованность данных.
 *
 * @param localHits обращения чтения, обслуженные локальным (внутрипроцессным)
 *                  уровнем кэша — без сетевого обмена; для многоуровневой
 *                  архитектуры это попадания в L1, для распределённых кэшей — 0
 */
public record SimulationResult(
        int totalRequests,
        int readRequests,
        int writeRequests,
        int hits,               // «чистые» попадания
        int staleHits,          // отдача устаревшей копии (SWR-семантика, §2.3)
        int misses,
        int localHits,
        int evictions,
        PerformanceStats performance,   // аспект 1: производительность
        EconomyStats economy,           // аспект 2: экономическая эффективность
        ConsistencyStats consistency    // аспект 3: согласованность
) {

    /** Перцентильные метрики и хвостовые задержки (§2.2, §2.3). */
    public record PerformanceStats(
            double p50Ms,
            double p95Ms,
            double p99Ms,
            double avgResponseMs,   // воспринимаемая пользователем средняя задержка
            double hitRate,         // доля обслуженных из кэша (hits + staleHits) / reads
            double throughputRps    // интенсивность потока, воспроизведённая моделью
    ) {}

    /**
     * Сырые телеметрические счётчики для калькуляции TCO по формуле (2.3):
     * C_mem — память, C_cpu — операции сериализации/десериализации,
     * C_net — сетевой трафик синхронизации и промахов к источнику.
     */
    public record EconomyStats(
            double peakMemoryUsedMb,
            double memoryUsagePercent,
            long serializationOps,
            long networkBytes
    ) {}

    /** Критерии согласованности (§1.2): свежесть, частота устаревших ответов, задержка инвалидации. */
    public record ConsistencyStats(
            int staleResponses,
            double staleShare,          // доля устаревших ответов среди чтений
            double avgStalenessMin,     // средний возраст данных при устаревшей отдаче, минут
            double invalidationDelayMs  // фактическое окно рассогласования
    ) {}

    static double percentile(double[] sortedSamples, double q) {
        if (sortedSamples.length == 0) return 0.0;
        int idx = (int) Math.ceil(q * sortedSamples.length) - 1;
        return sortedSamples[Math.max(0, Math.min(idx, sortedSamples.length - 1))];
    }

    static double[] sorted(double[] samples) {
        double[] copy = Arrays.copyOf(samples, samples.length);
        Arrays.sort(copy);
        return copy;
    }
}
