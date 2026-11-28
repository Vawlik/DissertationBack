package org.example.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

/**
 * Результат имитационного прогона стратегии на профиле нагрузки.
 * Хранит как агрегаты для многокритериальной модели, так и сырые телеметрические
 * счётчики (2.3) — исходные данные для калькуляции TCO.
 */
@Entity
@Table(name = "cache_results", indexes = @Index(name = "idx_cache_results_signature",
        columnList = "strategy_id, load_pattern, sim_signature"))
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class CacheResults {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "metric_id", nullable = true)
    private Metrics metrics;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "strategy_id", nullable = false)
    private Strategy strategy;

    @Column(name = "test_started", nullable = false)
    private LocalDateTime testStarted;

    @Column(name = "test_ended")
    private LocalDateTime testEnded;

    @Column(name = "hit_rate")
    private Double hitRate = 0.0;

    @Column(name = "miss_rate")
    private Double missRate = 0.0;

    @Column(name = "avg_latency")
    private Double avgLatency = 0.0;

    private Integer evictions = 0;

    @Enumerated(EnumType.STRING)
    @Column(name = "load_pattern", length = 50)
    private LoadPattern loadPattern;

    @Column(name = "memory_usage_percent")
    private Double memoryUsagePercent = 0.0;

    // ---- Перцентильные метрики и хвостовые задержки (§2.2) ----

    @Column(name = "p50_latency")
    private Double p50Latency = 0.0;

    @Column(name = "p95_latency")
    private Double p95Latency = 0.0;

    @Column(name = "p99_latency")
    private Double p99Latency = 0.0;

    @Column(name = "throughput_rps")
    private Double throughputRps = 0.0;

    /** Средняя воспринимаемая пользователем задержка (§2.3, SWR). */
    @Column(name = "perceived_avg_latency")
    private Double perceivedAvgLatency = 0.0;

    // ---- Счётчики потока ----

    @Column(name = "total_requests")
    private Integer totalRequests = 0;

    @Column(name = "hits")
    private Integer hits = 0;

    @Column(name = "misses")
    private Integer misses = 0;

    // ---- Критерии согласованности (§1.2) ----

    @Column(name = "stale_responses")
    private Integer staleResponses = 0;

    /** Средний возраст данных при устаревшей отдаче, минут. */
    @Column(name = "avg_staleness_min")
    private Double avgStalenessMin = 0.0;

    /** Окно актуализации: задержка инвалидации или TTL, мс. */
    @Column(name = "invalidation_delay_ms")
    private Double invalidationDelayMs = 0.0;

    // ---- Сырые телеметрические счётчики для TCO (2.3) ----

    @Column(name = "memory_used_mb")
    private Double memoryUsedMb = 0.0;

    @Column(name = "serialization_ops")
    private Long serializationOps = 0L;

    @Column(name = "network_bytes")
    private Long networkBytes = 0L;

    /** Сигнатура условий прогона для переиспользования результатов (§2.3). */
    @Column(name = "sim_signature", length = 32)
    private String simSignature;
}
