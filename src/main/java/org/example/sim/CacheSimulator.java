package org.example.sim;

import org.example.model.CacheStrategyType;
import org.example.model.LoadPattern;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

/**
 * Трассо-ориентированная имитационная модель кэширующего слоя (§2.2 магистерской).
 *
 * По трассе запросов, порождённой генератором Ципфа (2.2), воспроизводится поведение
 * архетипа стратегии: LRU-вытеснение при переполнении и два механизма поддержания
 * согласованности — инвалидация по записи (in-memory, Redis, Memcached) и TTL-модель
 * (CDN). Отдача устаревшей копии с отложенной актуализацией воспроизводит SWR-семантику
 * из §2.3: клиент мгновенно получает ответ, а «цена свежести» фиксируется отдельно
 * в метриках согласованности (раздельный учёт воспринимаемой задержки и устаревания).
 *
 * Все стратегии прогоняются через ОДНУ И ТУ ЖЕ трассу при одинаковом seed
 * (метод общих случайных чисел, CRN) — это снижает дисперсию сравнения альтернатив.
 */
public class CacheSimulator {

    /** Относительный размах гауссова джиттера латентности. */
    private static final double JITTER_SIGMA = 0.15;

    private final LoadPattern loadPattern;
    private final SimParams params;
    private final StrategySimProfile profile;

    /** Исход обращения чтения к кэшу. */
    private enum ReadOutcome { HIT, STALE, MISS }

    /** Состояние копии объекта в кэше. */
    private static final class Entry {
        boolean present;
        double copyPlacedAtSec;     // момент помещения копии (копия соответствует данным на этот момент)
        double staleUntilSec;       // INVALIDATION: устаревшая копия отдаётся до этого момента
        double pendingWriteAtSec;   // момент записи, сделавшей копию устаревшей
    }

    public CacheSimulator(CacheStrategyType type, LoadPattern loadPattern, SimParams params) {
        this.loadPattern = loadPattern;
        this.params = params;
        this.profile = StrategySimProfile.forType(type);
    }

    // ---- Дефолты параметров, зависящие от профиля нагрузки (§2.2) ----

    /** Дефолтный параметр Ципфа s: чем выше, тем сильнее концентрация обращений на «горячих» объектах. */
    public static double effectiveZipfS(LoadPattern pattern, SimParams params) {
        if (params != null && params.zipfS() != null && params.zipfS() > 0) {
            return params.zipfS();
        }
        return switch (pattern) {
            case READ_HEAVY -> 0.8;
            case WRITE_HEAVY -> 1.0;
            case ZIPF_DISTRIBUTION -> 1.3;
        };
    }

    /** Дефолтная доля записей: чтение-доминирующий / интенсивное обновление / высокая неоднородность. */
    public static double effectiveWriteShare(LoadPattern pattern, SimParams params) {
        if (params != null && params.writeShare() != null && params.writeShare() >= 0) {
            return params.writeShare();
        }
        return switch (pattern) {
            case READ_HEAVY -> 0.10;
            case WRITE_HEAVY -> 0.45;
            case ZIPF_DISTRIBUTION -> 0.15;
        };
    }

    public SimulationResult run() {
        int objectCount = params.objectCountOr();
        int traceLength = params.requestCountOr();
        double zipfS = effectiveZipfS(loadPattern, params);
        double writeShare = effectiveWriteShare(loadPattern, params);
        double rps = params.assumedRpsOr();
        double objectBytes = params.objectSizeKbOr() * 1024.0;

        ZipfTraceGenerator zipf = new ZipfTraceGenerator(objectCount, zipfS, params.seedOr());
        Random opRandom = new Random(params.seedOr() + 1);
        Random jitterRandom = new Random(params.seedOr() + 2);

        Map<Integer, Entry> state = new HashMap<>(objectCount * 2);
        long[] evictions = {0};
        // LRU-порядок: get/put обновляют позицию, при переполнении вытесняется старейший
        LinkedHashMap<Integer, Boolean> lruOrder = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> eldest) {
                if (size() > profile.capacityObjects()) {
                    Entry evicted = state.get(eldest.getKey());
                    if (evicted != null) {
                        evicted.present = false;
                    }
                    evictions[0]++;
                    return true;
                }
                return false;
            }
        };

        boolean ttlMode = profile.consistencyMode() == StrategySimProfile.ConsistencyMode.TTL;
        double ttlSec = profile.ttlMinutes() * 60.0;

        double[] latencySamples = new double[traceLength];
        long hits = 0, staleHits = 0, misses = 0, reads = 0, writes = 0;
        long serializationOps = 0, networkBytes = 0;
        double stalenessSumMin = 0.0;
        int peakCached = 0;

        for (int i = 0; i < traceLength; i++) {
            double nowSec = i / rps;
            int object = zipf.nextObject();
            Entry entry = state.computeIfAbsent(object, k -> new Entry());
            double latency;

            if (opRandom.nextDouble() < writeShare) {
                // ---- Запись: persist в источнике + трафик синхронизации узлов (2.3) ----
                writes++;
                latency = profile.writeLatencyMs();
                serializationOps++;
                networkBytes += (long) profile.replicationBytesPerWrite();
                if (entry.present) {
                    if (!ttlMode) {
                        if (profile.propagationDelayMs() > 0) {
                            // Копия остаётся отдаваемой, но устаревшей на окно распространения инвалидации
                            entry.pendingWriteAtSec = nowSec;
                            entry.staleUntilSec = nowSec + profile.propagationDelayMs() / 1000.0;
                        } else {
                            // Локальный кэш приложения: мгновенная инвалидация
                            entry.present = false;
                            entry.staleUntilSec = 0;
                            entry.pendingWriteAtSec = nowSec;
                        }
                    } else {
                        // TTL-модель: пурдж не выполняется, копия устаревает до истечения TTL
                        entry.pendingWriteAtSec = nowSec;
                    }
                }
            } else {
                // ---- Чтение: классификация исхода, затем действие ----
                reads++;
                ReadOutcome outcome = classify(entry, nowSec, ttlMode, ttlSec);
                latency = switch (outcome) {
                    case HIT -> {
                        hits++;
                        lruOrder.get(object); // касание LRU
                        yield profile.hitLatencyMs();
                    }
                    case STALE -> {
                        // Устаревшая отдача (SWR-семантика, §2.3)
                        staleHits++;
                        stalenessSumMin += (nowSec - entry.pendingWriteAtSec) / 60.0;
                        lruOrder.get(object);
                        yield profile.hitLatencyMs();
                    }
                    case MISS -> {
                        // Промах: выборка из источника (§1.1) — сериализация (C_cpu) и трафик
                        // «возврата к источнику» (C_net, §2.2), затем помещение копии в кэш
                        misses++;
                        serializationOps += 2;
                        networkBytes += (long) objectBytes;
                        double missLatency = profile.hitLatencyMs()
                                + profile.backendFetchMs()
                                + profile.routingMissExtraMs();
                        if (!entry.present) {
                            lruOrder.put(object, Boolean.TRUE); // при переполнении вытеснит старейший
                        }
                        entry.present = true;
                        entry.copyPlacedAtSec = nowSec;
                        entry.pendingWriteAtSec = nowSec;
                        entry.staleUntilSec = 0;
                        peakCached = Math.max(peakCached, lruOrder.size());
                        yield missLatency;
                    }
                };
            }

            latencySamples[i] = jitter(latency, jitterRandom);
        }

        double[] sorted = SimulationResult.sorted(latencySamples);
        double avgResponse = Arrays.stream(sorted).average().orElse(0);
        double hitRate = reads == 0 ? 0.0 : (double) (hits + staleHits) / reads;
        double staleShare = reads == 0 ? 0.0 : (double) staleHits / reads;
        double avgStalenessMin = staleHits == 0 ? 0.0 : stalenessSumMin / staleHits;
        double peakUsedMb = peakCached * params.objectSizeKbOr() / 1024.0;
        double memoryUsagePercent = Math.min(100.0, peakUsedMb / profile.memoryBudgetMb() * 100.0);
        // Окно актуализации: для TTL-архитектур — сам TTL, для инвалидации — задержка распространения
        double actualizationDelayMs = ttlMode ? profile.ttlMinutes() * 60_000.0 : profile.propagationDelayMs();

        return new SimulationResult(
                traceLength, (int) reads, (int) writes, (int) hits, (int) staleHits, (int) misses,
                (int) evictions[0],
                new SimulationResult.PerformanceStats(
                        SimulationResult.percentile(sorted, 0.50),
                        SimulationResult.percentile(sorted, 0.95),
                        SimulationResult.percentile(sorted, 0.99),
                        avgResponse, hitRate, rps),
                new SimulationResult.EconomyStats(peakUsedMb, memoryUsagePercent, serializationOps, networkBytes),
                new SimulationResult.ConsistencyStats(
                        (int) staleHits, staleShare, avgStalenessMin, actualizationDelayMs)
        );
    }

    /** Классификация исхода чтения без изменения состояния (чистая функция от текущего состояния). */
    private ReadOutcome classify(Entry entry, double nowSec, boolean ttlMode, double ttlSec) {
        if (!entry.present) {
            return ReadOutcome.MISS;
        }
        if (ttlMode) {
            if (nowSec >= entry.copyPlacedAtSec + ttlSec) {
                return ReadOutcome.MISS; // TTL истёк — нужна выборка
            }
            // Данные изменены после помещения копии → отдаётся устаревшая версия
            return entry.pendingWriteAtSec > entry.copyPlacedAtSec ? ReadOutcome.STALE : ReadOutcome.HIT;
        }
        if (entry.staleUntilSec > 0) {
            return nowSec < entry.staleUntilSec ? ReadOutcome.STALE : ReadOutcome.MISS; // окно прошло → инвалидация
        }
        return ReadOutcome.HIT;
    }

    private double jitter(double base, Random random) {
        double jittered = base * (1.0 + JITTER_SIGMA * random.nextGaussian());
        return Math.max(0.05, jittered);
    }
}
