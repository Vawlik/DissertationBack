package org.example.method;

import org.example.model.LoadPattern;
import org.example.model.TcoPrices;

import java.util.List;
import java.util.Map;

/**
 * Отчёт СППР о многокритериальной оценке (§2.3): ранжированный список
 * архитектурных альтернатив с оценкой их устойчивости.
 */
public record EvaluationReport(
        String recommendedStrategy,        // лучшая альтернатива по TOPSIS среди допустимых
        double recommendedScore,           // коэффициент близости к идеалу C_i
        List<Ranked> rankedList,           // ранжирование по убыванию C_i
        CrossValidation crossValidation,   // перекрёстная проверка взвешенной суммой MAUT
        List<String> paretoSet,            // множество Парето-оптимальных конфигураций
        Map<String, Double> stability,     // коэффициенты устойчивости (Монте-Карло)
        StabilityInfo stabilityInfo,       // условия анализа устойчивости
        Map<String, CriterionValues> criteriaMatrix, // матрица полезностей по листовым критериям
        List<Rejected> rejected,           // альтернативы, исключённые некомпенсаторным фильтром свежести
        AhpInfo ahp,                       // веса аспектов и метрики согласованности AHP
        Map<String, RawMetrics> rawMetrics,// сгруппированные метрики симуляции (три аспекта §1.2)
        ScenarioInfo scenario              // эффективные условия прогона
) {

    public record Ranked(String strategyName, double topsisScore, double weightedSumScore, boolean inParetoSet) {}

    public record CrossValidation(List<String> weightedSumRanking, boolean top1Match, double kendallTau, String verdict) {}

    /** Полезности листовых критериев: [p95-latency, hitRate, TCO, staleness, staleShare]. */
    public record CriterionValues(double uLatency, double uHitRate, double uTco, double uStaleness, double uStaleShare) {}

    public record Rejected(String strategyName, double avgStalenessMin, double thresholdMin, String reason) {}

    public record AhpInfo(double weightPerformance, double weightEconomy, double weightConsistency,
                          double weightLatency, double weightHitRate, double weightTco,
                          double weightStaleness, double weightStaleShare,
                          double lambdaMax, double consistencyRatio, boolean consistent) {}

    /**
     * Условия анализа устойчивости Монте-Карло.
     *
     * @param iterations         число прогонов
     * @param scenarioCount      число сценариев нагрузки в плане (1 — условия не варьировались)
     * @param weightPerturbation относительный размах возмущения весов критериев
     * @param loadPerturbation   относительный размах варьирования параметров нагрузки
     */
    public record StabilityInfo(int iterations, int scenarioCount,
                                double weightPerturbation, double loadPerturbation) {}

    /** Метрики симуляции, сгруппированные по трём аспектам критериев из §1.2. */
    public record RawMetrics(PerformanceMetrics performance, EconomyMetrics economy, ConsistencyMetrics consistency) {}

    /** @param localHits чтения, обслуженные локальным уровнем кэша без сетевого обмена (L1) */
    public record PerformanceMetrics(double p50Ms, double p95Ms, double p99Ms, double avgResponseMs,
                                     double hitRate, int evictions, int totalRequests, int hits,
                                     int misses, int localHits) {}

    public record EconomyMetrics(double tcoMonthlyUsd, double tcoNoCacheMonthlyUsd,
                                 double memoryUsagePercent, long serializationOps, long networkBytes,
                                 TcoCalculator.TcoBreakdown breakdown) {}

    public record ConsistencyMetrics(int staleResponses, double staleShare, double avgStalenessMin,
                                     double invalidationDelayMs) {}

    /** Эффективные условия прогона (с разрешёнными дефолтами профиля нагрузки и расценками TCO). */
    public record ScenarioInfo(LoadPattern loadPattern, double maxAllowedStalenessMin,
                               double zipfS, double writeShare, int requestCount, int objectCount,
                               double assumedRps, double objectSizeKb, TcoPrices tcoPrices) {}
}
