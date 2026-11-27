package org.example.model;

public enum LoadPattern {
    READ_HEAVY("Доминирование чтений"),
    WRITE_HEAVY("Интенсивное обновление"),
    ZIPF_DISTRIBUTION("Распределение Ципфа (реалистичная нагрузка)");

    private final String description;

    LoadPattern(String description) {
        this.description = description;
    }

    public String getDescription() {
        return description;
    }
}