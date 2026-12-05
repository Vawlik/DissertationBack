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
    @JoinColumn(name = "metric_id")
    private Metrics metrics;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "strategy_id", nullable = false)
    private Strategy strategy;

    @Column(name = "test_started", nullable = false)
    private LocalDateTime testStarted;

    @Column(name = "test_ended")
    private LocalDateTime testEnded;

    @Column(name = "hit_rate")
    @Builder.Default
    private Double hitRate = 0.0;

    @Column(name = "miss_rate")
    @Builder.Default
    private Double missRate = 0.0;

    @Column(name = "avg_latency")
    @Builder.Default
    private Double avgLatency = 0.0;

    @Builder.Default
    private Integer evictions = 0;

    @Enumerated(EnumType.STRING)
    @Column(name = "load_pattern", length = 50)
    private LoadPattern loadPattern;

    @Column(name = "memory_usage_percent")
    @Builder.Default
    private Double memoryUsagePercent = 0.0;

    @Column(name = "p50_latency")
    @Builder.Default
    private Double p50Latency = 0.0;

    @Column(name = "p95_latency")
    @Builder.Default
    private Double p95Latency = 0.0;

    @Column(name = "p99_latency")
    @Builder.Default
    private Double p99Latency = 0.0;

    @Column(name = "throughput_rps")
    @Builder.Default
    private Double throughputRps = 0.0;

    @Column(name = "perceived_avg_latency")
    @Builder.Default
    private Double perceivedAvgLatency = 0.0;


    @Column(name = "total_requests")
    @Builder.Default
    private Integer totalRequests = 0;

    @Column(name = "hits")
    @Builder.Default
    private Integer hits = 0;

    @Column(name = "misses")
    @Builder.Default
    private Integer misses = 0;

    /** Чтения, обслуженные локальным (внутрипроцессным) уровнем кэша без сетевого обмена. */
    @Column(name = "local_hits")
    @Builder.Default
    private Integer localHits = 0;

    // ---- Критерии согласованности (§1.2) ----

    @Column(name = "stale_responses")
    @Builder.Default
    private Integer staleResponses = 0;

    /** Средний возраст данных при устаревшей отдаче, минут. */
    @Column(name = "avg_staleness_min")
    @Builder.Default
    private Double avgStalenessMin = 0.0;

    /** Окно актуализации: задержка инвалидации или TTL, мс. */
    @Column(name = "invalidation_delay_ms")
    @Builder.Default
    private Double invalidationDelayMs = 0.0;

    // ---- Сырые телеметрические счётчики для TCO (2.3) ----

    @Column(name = "memory_used_mb")
    @Builder.Default
    private Double memoryUsedMb = 0.0;

    @Column(name = "serialization_ops")
    @Builder.Default
    private Long serializationOps = 0L;

    @Column(name = "network_bytes")
    @Builder.Default
    private Long networkBytes = 0L;

    @Column(name = "sim_signature", length = 32)
    private String simSignature;
}
