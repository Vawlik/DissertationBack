package org.example.model;

import lombok.Getter;

/**
 * Архетипы кэширующих слоёв (§1.1): каждому соответствует профиль
 * имитационного моделирования {@link org.example.sim.StrategySimProfile}.
 */
@Getter
public enum CacheStrategyType {
    IN_MEMORY("Локальный in-memory кэш (Caffeine, EhCache)"),
    REDIS_STANDALONE("Одиночный инстанс Redis"),
    REDIS_CLUSTER("Кластер Redis для распределённого кэширования"),
    MEMCACHED("Распределённая система кэширования Memcached"),
    CDN_EDGE("CDN и Edge-кэширование (Cloudflare, CloudFront)"),
    TIERED_LOCAL_REDIS("Двухуровневый кэш: локальный in-memory (L1) + Redis (L2)");

    private final String description;

    CacheStrategyType(String description) {
        this.description = description;
    }
}