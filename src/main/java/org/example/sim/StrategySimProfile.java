package org.example.sim;

import org.example.model.CacheStrategyType;

import java.util.List;

/**
 * Архетипные параметры кэширующего слоя для имитационного моделирования.
 * Порядки величин соответствуют типичным характеристикам уровней иерархии
 * кэширования из §1.1 магистерской: клиентское/CDN → reverse proxy → in-memory.
 * Величины — обоснованные допущения модели (приводятся в тексте диссертации):
 * latency — типовые сетевые/вычислительные задержки уровня; capacity — ёмкость
 * в объектах; memoryBudget — выделенная память узла для расчёта C_mem (2.3).
 * <p>
 * Многоуровневая архитектура (§1.1, «локальный кэш + Redis») задаётся списком
 * уровней {@code tiers} от ближнего к дальнему; остальные компоненты такого
 * профиля — сводная характеристика архитектуры «в целом»: задержка обращения и
 * ёмкость по уровням, выборка из источника и синхронизация — по дальнему уровню.
 * У одноуровневого профиля список пуст, и {@link #tiers()} возвращает его самого.
 *
 * @param tiers уровни кэширования; пустой список — одноуровневая архитектура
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
        double replicationBytesPerWrite, // сетевой трафик синхронизации на запись (C_net, 2.3)
        List<StrategySimProfile> tiers
) {

    /** Механизм поддержания согласованности (§1.1, §2.2). */
    public enum ConsistencyMode {
        /** Инвалидация по записи: копия устаревает на propagationDelay, затем вытесняется. */
        INVALIDATION,
        /** TTL-модель (CDN): копия отдаётся до истечения TTL, записи её «устаревают». */
        TTL
    }

    // ---- Одноуровневые профили ----

    // Локальный кэш в heap приложения (Caffeine/EhCache): без сети, мгновенная инвалидация
    private static final StrategySimProfile IN_MEMORY_PROFILE = new StrategySimProfile(
            10_000, 0.3, 30.0, 0.0, 25.0,
            ConsistencyMode.INVALIDATION, 0, 0.0,
            0, 512, 0.0);
    // Одиночный Redis: сетевой RTT ~1.5мс, инвалидация распространяется быстро
    private static final StrategySimProfile REDIS_STANDALONE_PROFILE = new StrategySimProfile(
            50_000, 1.5, 30.0, 2.0, 25.0,
            ConsistencyMode.INVALIDATION, 0, 5.0,
            1, 1024, 512.0);
    // Кластер Redis: маршрутизация по хеш-слотам, распространение инвалидации между узлами
    private static final StrategySimProfile REDIS_CLUSTER_PROFILE = new StrategySimProfile(
            150_000, 2.5, 35.0, 5.0, 30.0,
            ConsistencyMode.INVALIDATION, 0, 50.0,
            4, 3072, 1024.0);
    // Memcached: клиентский хеш (consistent hashing), без персистентности
    private static final StrategySimProfile MEMCACHED_PROFILE = new StrategySimProfile(
            40_000, 1.2, 30.0, 2.0, 25.0,
            ConsistencyMode.INVALIDATION, 0, 10.0,
            2, 1024, 512.0);
    // CDN/Edge: большая ёмкость, TTL-модель согласованности, промах идёт до origin
    private static final StrategySimProfile CDN_EDGE_PROFILE = new StrategySimProfile(
            1_000_000, 15.0, 120.0, 0.0, 60.0,
            ConsistencyMode.TTL, 10.0, 0.0,
            1, 4096, 2048.0);

    // ---- Многоуровневые профили ----

    // L1 — локальный кэш приложения, L2 — одиночный Redis. Сводный профиль: задержка
    // обращения как у L1, ёмкость и бюджет памяти — сумма уровней (1536 МБ), источник
    // и трафик синхронизации — как у Redis
    private static final StrategySimProfile TIERED_LOCAL_REDIS_PROFILE = new StrategySimProfile(
            60_000, 0.3, 30.0, 2.0, 25.0,
            ConsistencyMode.INVALIDATION, 0, 5.0,
            1, 1536, 512.0,
            List.of(IN_MEMORY_PROFILE, REDIS_STANDALONE_PROFILE));

    public StrategySimProfile(int capacityObjects, double hitLatencyMs, double backendFetchMs,
                              double routingMissExtraMs, double writeLatencyMs,
                              ConsistencyMode consistencyMode, double ttlMinutes,
                              double propagationDelayMs, int nodes, double memoryBudgetMb,
                              double replicationBytesPerWrite) {
        this(capacityObjects, hitLatencyMs, backendFetchMs, routingMissExtraMs, writeLatencyMs,
                consistencyMode, ttlMinutes, propagationDelayMs, nodes, memoryBudgetMb,
                replicationBytesPerWrite, List.of());
    }

    /** Уровни кэширования от ближнего (L1) к дальнему; у одноуровневого профиля — сам профиль. */
    @Override
    public List<StrategySimProfile> tiers() {
        return tiers.isEmpty() ? List.of(this) : tiers;
    }

    /** Уровень работает внутри процесса приложения — без сети и инфраструктурных узлов. */
    public boolean isLocal() {
        return nodes == 0;
    }

    public static StrategySimProfile forType(CacheStrategyType type) {
        return switch (type) {
            case IN_MEMORY -> IN_MEMORY_PROFILE;
            case REDIS_STANDALONE -> REDIS_STANDALONE_PROFILE;
            case REDIS_CLUSTER -> REDIS_CLUSTER_PROFILE;
            case MEMCACHED -> MEMCACHED_PROFILE;
            case CDN_EDGE -> CDN_EDGE_PROFILE;
            case TIERED_LOCAL_REDIS -> TIERED_LOCAL_REDIS_PROFILE;
        };
    }
}
