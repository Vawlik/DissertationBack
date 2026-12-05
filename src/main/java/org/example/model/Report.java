package org.example.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

/**
 * Отчёт о многокритериальной оценке. Привязан к учётной записи владельца:
 * пользователь видит только свои отчёты, администратор — все.
 * Отсутствие владельца ({@code user == null}) — исторические записи, созданные
 * до введения ролевой модели (доступны только администратору).
 */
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

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;
}
