package org.example.sim;

/**
 * Параметры имитационного моделирования нагрузки (§2.2 магистерской).
 * Любой параметр может быть null — тогда применяется значение по умолчанию,
 * зависящее от профиля нагрузки (см. CacheSimulator.effectiveZipfS /
 * CacheSimulator.effectiveWriteShare) или константы модели.
 * Модель детерминирована: фиксированный seed обеспечивает воспроизводимость
 * экспериментов («воспроизводимость и научная строгость», §2.3).
 */
public record SimParams(
        Integer objectCount,      // N — число уникальных объектов (2.2)
        Integer requestCount,     // длина трассы (число запросов)
        Double zipfS,             // s — параметр Ципфа (2.2); null → дефолт по профилю
        Double writeShare,        // доля записей; null → дефолт по профилю
        Double assumedRps,        // интенсивность потока для перевода трассы во время (TTL/staleness)
        Double objectSizeKb,      // средний размер объекта, КБ
        Long seed                 // базовый seed генератора случайных чисел
) {
    public static final int DEFAULT_OBJECT_COUNT = 1_000;
    public static final int DEFAULT_REQUEST_COUNT = 50_000;
    public static final double DEFAULT_RPS = 200.0;
    public static final double DEFAULT_OBJECT_SIZE_KB = 1.0;
    public static final long DEFAULT_SEED = 42L;

    /** Параметры, для которых применяются значения по умолчанию. */
    public static SimParams defaults() {
        return new SimParams(null, null, null, null, null, null, null);
    }

    public int objectCountOr() {
        return objectCount != null && objectCount > 0 ? objectCount : DEFAULT_OBJECT_COUNT;
    }

    public int requestCountOr() {
        return requestCount != null && requestCount > 0 ? requestCount : DEFAULT_REQUEST_COUNT;
    }

    public double assumedRpsOr() {
        return assumedRps != null && assumedRps > 0 ? assumedRps : DEFAULT_RPS;
    }

    public double objectSizeKbOr() {
        return objectSizeKb != null && objectSizeKb > 0 ? objectSizeKb : DEFAULT_OBJECT_SIZE_KB;
    }

    public long seedOr() {
        return seed != null ? seed : DEFAULT_SEED;
    }
}
