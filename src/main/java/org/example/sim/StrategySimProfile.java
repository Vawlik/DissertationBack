package org.example.sim;

import org.example.model.CacheStrategyType;

/**
 * Архетипные параметры кэширующего слоя для имитационного моделирования.
 * Порядки величин соответствуют типичным характеристикам уровней иерархии
 * кэширования из §1.1 магистерской: клиентское/CDN → reverse proxy → in-memory.
 *
 * Величины — обоснованные допущения модели (приводятся в тексте диссертации):
 * latency — типовые сетевые/вычислительные задержки уровня; capacity — ёмкость
 * в объектах; memoryBudget — выделенная память узла для расчёта C_mem (2.3).
 */
public record StrategySimProfile(
        int capacityObjects,        // ёмкость кэша, объектов
        double hitLatencyMs,        // задержка обращения к кэшу (hit)
        double backendFetchMs,      // задержка выборки из источника при miss
        double routingMissExtraMs,  // доп. задержка маршрутизации/промаха уровня
        double writeLatencyMs,      // задержка записи в источник (+инвалидация/пурдж)
        ConsistencyMode consistencyMode,
        double ttlMinutes,          // TTL для TTL-режима (CDN)
        double propagationDelayMs,  // задержка распространения инвалидации
        int nodes,                  // число узлов инфраструктуры (для C_ops в 2.3)
        double memoryBudgetMb,      // бюджет памяти (для memory_usage_percent)
        double replicationBytesPerWrite // сетевой трафик синхронизации на запись (C_net, 2.3)
) {

    /** Механизм поддержания согласованности (§1.1, §2.2). */
    public enum ConsistencyMode {
        /** Инвалидация по записи: копия устаревает на propagationDelay, затем вытесняется. */
        INVALIDATION,
        /** TTL-модель (CDN): копия отдаётся до истечения TTL, записи её «устаревают». */
        TTL
    }

    public static StrategySimProfile forType(CacheStrategyType type) {
        return switch (type) {
            // Локальный кэш в heap приложения (Caffeine/EhCache): без сети, мгновенная инвалидация
            case IN_MEMORY -> new StrategySimProfile(
                    10_000, 0.3, 30.0, 0.0, 25.0,
                    ConsistencyMode.INVALIDATION, 0, 0.0,
                    0, 512, 0.0);
            // Одиночный Redis: сетевой RTT ~1.5мс, инвалидация распространяется быстро
            case REDIS_STANDALONE -> new StrategySimProfile(
                    50_000, 1.5, 30.0, 2.0, 25.0,
                    ConsistencyMode.INVALIDATION, 0, 5.0,
                    1, 1024, 512.0);
            // Кластер Redis: маршрутизация по хеш-слотам, распространение инвалидации между узлами
            case REDIS_CLUSTER -> new StrategySimProfile(
                    150_000, 2.5, 35.0, 5.0, 30.0,
                    ConsistencyMode.INVALIDATION, 0, 50.0,
                    4, 3072, 1024.0);
            // Memcached: клиентский хеш (consistent hashing), без персистентности
            case MEMCACHED -> new StrategySimProfile(
                    40_000, 1.2, 30.0, 2.0, 25.0,
                    ConsistencyMode.INVALIDATION, 0, 10.0,
                    2, 1024, 512.0);
            // CDN/Edge: большая ёмкость, TTL-модель согласованности, промах идёт до origin
            case CDN_EDGE -> new StrategySimProfile(
                    1_000_000, 15.0, 120.0, 0.0, 60.0,
                    ConsistencyMode.TTL, 10.0, 0.0,
                    1, 4096, 2048.0);
        };
    }
}
