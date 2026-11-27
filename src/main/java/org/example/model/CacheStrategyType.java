package org.example.model;

public enum CacheStrategyType {
    IN_MEMORY("Локальный in-memory кэш (Caffeine, EhCache)"),
    REDIS_STANDALONE("Одиночный инстанс Redis"),
    REDIS_CLUSTER("Кластер Redis для распределённого кэширования"),
    MEMCACHED("Распределённая система кэширования Memcached"),
    CDN_EDGE("CDN и Edge-кэширование (Cloudflare, CloudFront)");

    private final String description;

    CacheStrategyType(String description) {
        this.description = description;
    }

    public String getDescription() {
        return description;
    }
}