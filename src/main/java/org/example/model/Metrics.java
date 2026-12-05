package org.example.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import java.time.LocalDateTime;

@Entity
@Table(name = "metrics")
/*
  Телеметрия приложения (legacy-справочник измерений).
  Сохранена для совместимости схемы БД: результаты симуляций ссылаются
  на неё через nullable-связь в CacheResults.
 */
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class Metrics {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false, length = 100)
    private String applicationId;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "total_requests")
    @Builder.Default
    private Integer totalRequests = 0;

    @Column(name = "cache_hits")
    @Builder.Default
    private Integer cacheHits = 0;

    @Column(name = "cache_misses")
    @Builder.Default
    private Integer cacheMisses = 0;

    @Column(name = "avg_latency_ms")
    @Builder.Default
    private Double avgLatencyMs = 0.0;

    @Column(name = "throughput_rps")
    @Builder.Default
    private Double throughputRps = 0.0;

    @Column(name = "memory_usage_percent")
    @Builder.Default
    private Double memoryUsagePercent = 0.0;
}