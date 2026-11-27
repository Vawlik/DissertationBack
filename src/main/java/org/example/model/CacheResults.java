package org.example.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "cache_results")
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
    private LoadPattern loadPattern; // <-- БЫЛО String, СТАЛО enum

    @Column(name = "memory_usage_percent")
    private Double memoryUsagePercent = 0.0; // <-- ДОБАВЛЕНО
}