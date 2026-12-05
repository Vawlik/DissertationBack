package org.example.model;

import lombok.Getter;

/**
 * Профили нагрузки имитационного моделирования (§2.2): определяют дефолтные
 * параметр Ципфа s и долю записей (см. CacheSimulator).
 */
@Getter
public enum LoadPattern {
    READ_HEAVY("Доминирование чтений"),
    WRITE_HEAVY("Интенсивное обновление"),
    ZIPF_DISTRIBUTION("Распределение Ципфа (реалистичная нагрузка)");

    private final String description;

    LoadPattern(String description) {
        this.description = description;
    }
}