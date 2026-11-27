package org.example.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "reports")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Report {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "summary", columnDefinition = "TEXT")
    private String summary;

    @Column(name = "comparison_table", columnDefinition = "TEXT")
    private String comparisonTable;

    @Column(name = "recommended_strategy")
    private String recommendedStrategy;

    @Column(name = "generated_at", nullable = false)
    private LocalDateTime generatedAt;
}