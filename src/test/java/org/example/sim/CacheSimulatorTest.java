package org.example.sim;

import org.example.model.CacheStrategyType;
import org.example.model.LoadPattern;
import org.junit.jupiter.api.Test;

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
    void вытеснениеLRU_срабатываетТолькоПриПревышенииЁмкости() {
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
    void cdnТЛТ_отдаётУстаревшиеКопииПослеЗаписи_инвалидацияНет() {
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
    void кластер_имеетОкноРассогласованияИнвалидации() {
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
    void репликацияЗаписей_увеличиваетСетевойТрафикРаспределённыхСлоёв() {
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
    void детерминизм_повторныйПрогон_идентичен() {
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
    void профилиНагрузки_различаются() {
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
}
