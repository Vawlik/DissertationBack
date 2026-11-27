package org.example.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import java.time.LocalDateTime;

@Entity
@Table(name = "metrics")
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
    private Integer totalRequests = 0;

    @Column(name = "cache_hits")
    private Integer cacheHits = 0;

    @Column(name = "cache_misses")
    private Integer cacheMisses = 0;

    @Column(name = "avg_latency_ms")
    private Double avgLatencyMs = 0.0;

    @Column(name = "throughput_rps")
    private Double throughputRps = 0.0;

    // ДОБАВЛЕНО НОВОЕ ПОЛЕ
    @Column(name = "memory_usage_percent")
    private Double memoryUsagePercent = 0.0;
}