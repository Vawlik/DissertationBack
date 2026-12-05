package org.example.sim;

import org.example.model.CacheStrategyType;
import org.example.model.LoadPattern;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Поведенческие проверки имитационной модели кэширующих слоёв (§2.2).
 */
class CacheSimulatorTest {

    private static SimParams params(Integer objectCount, Integer requestCount,
                                    Double zipfS, Double writeShare) {
        return new SimParams(objectCount, requestCount, zipfS, writeShare, null, null, 42L);
    }

    @Test
    void lruEvictionTriggersOnlyAboveCapacity() {
        // Ёмкость IN_MEMORY — 10 000 объектов; почти плоский Ципф (s→0)
        // заставляет трассу коснуться почти всех уникальных объектов
        SimulationResult fits = new CacheSimulator(
                CacheStrategyType.IN_MEMORY, LoadPattern.READ_HEAVY,
                params(5_000, 10_000, 0.05, 0.0)).run();
        assertEquals(0, fits.evictions(), "кэш вместил все объекты — вытеснений быть не должно");

        SimulationResult overflows = new CacheSimulator(
                CacheStrategyType.IN_MEMORY, LoadPattern.READ_HEAVY,
                params(20_000, 30_000, 0.05, 0.0)).run();
        assertTrue(overflows.evictions() > 0,
                "при objectCount > capacity должны появиться вытеснения");
        assertTrue(overflows.performance().hitRate() < fits.performance().hitRate(),
                "переполненный кэш должен уступать по коэффициенту попадания");
    }

    @Test
    void cdnTtlServesStaleCopiesAfterWriteInvalidationDoesNot() {
        // Один объект, половина операций — записи: TTL-модель накапливает устаревание,
        // мгновенная инвалидация локального кэша — нет
        SimParams p = params(1, 2_000, 1.0, 0.5);
        SimulationResult cdn = new CacheSimulator(
                CacheStrategyType.CDN_EDGE, LoadPattern.WRITE_HEAVY, p).run();
        SimulationResult local = new CacheSimulator(
                CacheStrategyType.IN_MEMORY, LoadPattern.WRITE_HEAVY, p).run();

        assertTrue(cdn.consistency().staleResponses() > 0,
                "при TTL-модели после записи должны отдаваться устаревшие копии");
        assertTrue(cdn.consistency().avgStalenessMin() > 0.0,
                "возраст устаревших данных должен фиксироваться");
        assertEquals(0, local.consistency().staleResponses(),
                "мгновенная инвалидация не должна отдавать устаревшие копии");
    }

    @Test
    void clusterHasInvalidationSkewWindow() {
        // Распространение инвалидации между узлами (50 мс) создаёт короткое окно устаревания
        SimulationResult cluster = new CacheSimulator(
                CacheStrategyType.REDIS_CLUSTER, LoadPattern.READ_HEAVY,
                params(2_000, 20_000, 1.0, 0.3)).run();
        assertTrue(cluster.consistency().staleResponses() > 0,
                "в окне распространения инвалидации должны фиксироваться устаревшие отдачи");
        assertTrue(cluster.consistency().avgStalenessMin() * 60_000.0
                        <= StrategySimProfile.forType(CacheStrategyType.REDIS_CLUSTER).propagationDelayMs() + 1e-6,
                "устаревание в режиме инвалидации не может превышать задержку распространения");
    }

    @Test
    void writeReplicationIncreasesNetworkTrafficOfDistributedLayers() {
        // Одинаковая трасса (CRN): сетевой трафик распределённого кэша выше локального
        SimParams p = params(2_000, 20_000, 1.0, 0.3);
        SimulationResult local = new CacheSimulator(
                CacheStrategyType.IN_MEMORY, LoadPattern.READ_HEAVY, p).run();
        SimulationResult redis = new CacheSimulator(
                CacheStrategyType.REDIS_STANDALONE, LoadPattern.READ_HEAVY, p).run();

        assertTrue(redis.economy().networkBytes() > local.economy().networkBytes(),
                "репликация на запись должна добавлять трафик синхронизации (C_net, 2.3)");
        assertTrue(redis.economy().serializationOps() > 0 && local.economy().serializationOps() > 0,
                "операции сериализации должны фиксироваться (C_cpu, 2.3)");
    }

    @Test
    void determinismRepeatedRunIsIdentical() {
        SimParams p = params(1_000, 10_000, null, null);
        SimulationResult r1 = new CacheSimulator(
                CacheStrategyType.REDIS_STANDALONE, LoadPattern.ZIPF_DISTRIBUTION, p).run();
        SimulationResult r2 = new CacheSimulator(
                CacheStrategyType.REDIS_STANDALONE, LoadPattern.ZIPF_DISTRIBUTION, p).run();
        assertEquals(r1.performance().hitRate(), r2.performance().hitRate(), 1e-12);
        assertEquals(r1.consistency().avgStalenessMin(), r2.consistency().avgStalenessMin(), 1e-12);
        assertEquals(r1.evictions(), r2.evictions());
    }

    @Test
    void loadProfilesDiffer() {
        SimParams p = params(1_000, 20_000, null, null);
        // Инвалидация по записи: каждая запись инвалидирует копию → промахи растут с долей записей
        double readHeavy = new CacheSimulator(
                CacheStrategyType.IN_MEMORY, LoadPattern.READ_HEAVY, p).run().performance().hitRate();
        double writeHeavy = new CacheSimulator(
                CacheStrategyType.IN_MEMORY, LoadPattern.WRITE_HEAVY, p).run().performance().hitRate();
        assertTrue(readHeavy > writeHeavy,
                "чтение-доминирующий профиль должен быть благоприятнее для инвалидационных стратегий");
        // TTL-модель: доля устаревших ответов растёт с интенсивностью обновления
        double staleReadHeavy = new CacheSimulator(
                CacheStrategyType.CDN_EDGE, LoadPattern.READ_HEAVY, p).run().consistency().staleShare();
        double staleWriteHeavy = new CacheSimulator(
                CacheStrategyType.CDN_EDGE, LoadPattern.WRITE_HEAVY, p).run().consistency().staleShare();
        assertTrue(staleWriteHeavy > staleReadHeavy,
                "интенсивное обновление должно увеличивать долю устаревших ответов CDN");
    }

    // ---- Многоуровневая архитектура: локальный кэш (L1) + Redis (L2) ----

    @Test
    void twoLevelCacheKeepsRemoteHitRateAndServesHotSetLocally() {
        // Рабочий набор (30 000 объектов) не помещается в L1 (10 000), но помещается в Redis (50 000)
        SimParams p = new SimParams(30_000, 60_000, null, 0.10, 200.0, 1.0, 42L);
        SimulationResult local = new CacheSimulator(CacheStrategyType.IN_MEMORY, LoadPattern.READ_HEAVY, p).run();
        SimulationResult redis = new CacheSimulator(CacheStrategyType.REDIS_STANDALONE, LoadPattern.READ_HEAVY, p).run();
        SimulationResult tiered = new CacheSimulator(CacheStrategyType.TIERED_LOCAL_REDIS, LoadPattern.READ_HEAVY, p).run();

        assertAll(
                () -> assertTrue(tiered.performance().hitRate() > local.performance().hitRate(),
                        "L2 должен поглощать вытеснения L1"),
                () -> assertEquals(redis.performance().hitRate(), tiered.performance().hitRate(), 1e-12,
                        "доля попаданий двухуровневой архитектуры совпадает с Redis"),
                () -> assertTrue(tiered.performance().avgResponseMs() < redis.performance().avgResponseMs(),
                        "горячий набор обслуживается L1 без сетевого обмена"),
                () -> assertTrue(tiered.localHits() > 0 && tiered.localHits() < tiered.hits(),
                        "часть попаданий обслуживает L1, остальное — Redis"),
                () -> assertEquals(local.evictions(), tiered.evictions(),
                        "вытеснения происходят только в L1"),
                () -> assertEquals(redis.economy().networkBytes(), tiered.economy().networkBytes(),
                        "трафик к источнику и синхронизация записей — как у Redis"),
                () -> assertEquals(local.economy().peakMemoryUsedMb() + redis.economy().peakMemoryUsedMb(),
                        tiered.economy().peakMemoryUsedMb(), 1e-12,
                        "память занимает каждый уровень")
        );
    }

    @Test
    void staleCopyOfRemoteTierIsNotPromotedToLocalTier() {
        // Рабочий набор по умолчанию помещается в L1. После записи L1 инвалидируется мгновенно,
        // и чтение попадает на Redis в окно распространения инвалидации. Если бы устаревшая
        // копия поднималась в L1, следующих устаревших отдач было бы меньше, чем у одиночного Redis
        for (LoadPattern pattern : LoadPattern.values()) {
            SimulationResult redis = new CacheSimulator(
                    CacheStrategyType.REDIS_STANDALONE, pattern, SimParams.defaults()).run();
            SimulationResult tiered = new CacheSimulator(
                    CacheStrategyType.TIERED_LOCAL_REDIS, pattern, SimParams.defaults()).run();
            assertAll(
                    () -> assertEquals(redis.consistency().staleResponses(), tiered.consistency().staleResponses(),
                            pattern + ": окно устаревания"),
                    () -> assertEquals(redis.hits(), tiered.hits(), pattern + ": чистые попадания"),
                    () -> assertEquals(redis.misses(), tiered.misses(), pattern + ": промахи")
            );
        }
    }

    @Test
    void localHitsAreCountedOnlyForInProcessTier() {
        SimulationResult local = new CacheSimulator(
                CacheStrategyType.IN_MEMORY, LoadPattern.READ_HEAVY, SimParams.defaults()).run();
        SimulationResult redis = new CacheSimulator(
                CacheStrategyType.REDIS_STANDALONE, LoadPattern.READ_HEAVY, SimParams.defaults()).run();
        SimulationResult tiered = new CacheSimulator(
                CacheStrategyType.TIERED_LOCAL_REDIS, LoadPattern.READ_HEAVY, SimParams.defaults()).run();

        assertEquals(local.hits(), local.localHits(), "каждое попадание локального кэша — без сети");
        assertEquals(0, redis.localHits(), "каждое попадание Redis — сетевой обмен");
        assertEquals(tiered.hits(), tiered.localHits(), "рабочий набор помещается в L1 — Redis не нужен");
    }

    // ---- Регрессия модели: числовые значения на дефолтном сценарии ----

    /**
     * Модель детерминирована, поэтому ключевые метрики архетипов на дефолтном сценарии
     * (READ_HEAVY, N = 1000, трасса 50 000, seed 42) воспроизводятся точно. Изменение любого
     * из этих чисел означает изменение самой модели, а не случайность прогона.
     */
    @Test
    void archetypeMetricsOnDefaultScenarioAreReproducible() {
        assertDefaultScenario(CacheStrategyType.IN_MEMORY,
                39771, 0, 5266, 39771,
                0.3147282905283719, 31.15263247904139, 5.919428113671584,
                15_495L, 5_392_384L);
        assertDefaultScenario(CacheStrategyType.REDIS_STANDALONE,
                39768, 6, 5263, 0,
                1.5736277871940056, 33.9593912814048, 7.209111247618384,
                15_489L, 7_930_368L);
        assertDefaultScenario(CacheStrategyType.REDIS_CLUSTER,
                39424, 384, 5229, 0,
                2.6222924289341147, 42.89285116766659, 9.42134667422348,
                15_421L, 10_436_608L);
        assertDefaultScenario(CacheStrategyType.MEMCACHED,
                39728, 54, 5255, 0,
                1.2588542756520662, 33.655277329631026, 6.9329076370557665,
                15_473L, 7_922_176L);
        assertDefaultScenario(CacheStrategyType.CDN_EDGE,
                8112, 35925, 1000, 0,
                15.380663429320082, 64.76912535068212, 21.87660074029213,
                6_963L, 11_188_224L);
        assertDefaultScenario(CacheStrategyType.TIERED_LOCAL_REDIS,
                39768, 6, 5263, 39768,
                0.31473111503528334, 34.237102351292066, 6.286523365845726,
                15_489L, 7_930_368L);
    }

    private static void assertDefaultScenario(CacheStrategyType type,
                                              int hits, int staleHits, int misses, int localHits,
                                              double p50Ms, double p95Ms, double avgResponseMs,
                                              long serializationOps, long networkBytes) {
        SimulationResult r = new CacheSimulator(type, LoadPattern.READ_HEAVY, SimParams.defaults()).run();
        assertAll(type.name(),
                () -> assertEquals(hits, r.hits(), "hits"),
                () -> assertEquals(staleHits, r.staleHits(), "staleHits"),
                () -> assertEquals(misses, r.misses(), "misses"),
                () -> assertEquals(localHits, r.localHits(), "localHits"),
                () -> assertEquals(p50Ms, r.performance().p50Ms(), "p50"),
                () -> assertEquals(p95Ms, r.performance().p95Ms(), "p95"),
                () -> assertEquals(avgResponseMs, r.performance().avgResponseMs(), "avg"),
                () -> assertEquals(serializationOps, r.economy().serializationOps(), "serializationOps"),
                () -> assertEquals(networkBytes, r.economy().networkBytes(), "networkBytes")
        );
    }
}
