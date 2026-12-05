package org.example.model;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "users")
/*
  Учётная запись СППР. Роль определяет доступ: ROLE_USER — свои отчёты,
  ROLE_ADMIN — все отчёты и управление справочником стратегий.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false)
    private String username;

    @Column(nullable = false)
    private String password;

    @Column(nullable = false)
    private String role;
}