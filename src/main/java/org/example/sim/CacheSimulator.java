package org.example.sim;

import org.example.model.CacheStrategyType;
import org.example.model.LoadPattern;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Трассо-ориентированная имитационная модель кэширующего слоя (§2.2 магистерской).
 * По трассе запросов, порождённой генератором Ципфа (2.2), воспроизводится поведение
 * архетипа стратегии: LRU-вытеснение при переполнении и два механизма поддержания
 * согласованности — инвалидация по записи (in-memory, Redis, Memcached) и TTL-модель
 * (CDN). Отдача устаревшей копии с отложенной актуализацией воспроизводит SWR-семантику
 * из §2.3: клиент мгновенно получает ответ, а «цена свежести» фиксируется отдельно
 * в метриках согласованности (раздельный учёт воспринимаемой задержки и устаревания).
 * Все стратегии прогоняются через ОДНУ И ТУ ЖЕ трассу при одинаковом seed
 * (метод общих случайных чисел, CRN) — это снижает дисперсию сравнения альтернатив.
 * <p>
 * Многоуровневая архитектура (§1.1, «локальный кэш + Redis») моделируется
 * последовательным опросом уровней от ближнего к дальнему (look-through):
 * попадание на уровне i стоит суммы задержек опроса уровней 0…i; свежая копия
 * дальнего уровня поднимается в ближние (обратное заполнение), устаревшая —
 * отдаётся, но не поднимается; промах на всех уровнях — выборка из источника
 * и заполнение каждого уровня; запись устаревает копии на всех уровнях
 * по их механизмам согласованности.
 * <p>
 * Допущение модели по стоимости: попадание на любом уровне кэша не создаёт трафика
 * к источнику и операций сериализации — C_net учитывает только обмен с источником
 * и синхронизацию узлов. Поэтому результаты одноуровневых архетипов описываются
 * теми же формулами, что и до появления многоуровневой модели.
 */
public class CacheSimulator {

    /** Относительный размах гауссова джиттера латентности. */
    private static final double JITTER_SIGMA = 0.15;

    /** Исход обращения к уровню кэша. */
    private enum Outcome { HIT, STALE, MISS }

    /** Состояние копии объекта в кэше уровня. */
    private static final class Entry {
        boolean present;
        double copyPlacedAtSec;     // момент помещения копии (копия соответствует данным на этот момент)
        double staleUntilSec;       // INVALIDATION: устаревшая копия отдаётся до этого момента
        double pendingWriteAtSec;   // момент записи, сделавшей копию устаревшей
    }

    /** Результат чтения: задержка, обслуживший уровень (−1 — промах на всех уровнях). */
    private record ReadResult(double latencyMs, int servedBy, boolean stale, double stalenessMin) {
    }

    /** Состояние одного уровня кэширования: копии объектов, LRU-порядок и счётчики уровня. */
    private static final class TierState {
        private final StrategySimProfile tier;
        private final boolean ttlMode;
        private final double ttlSec;
        private final Map<Integer, Entry> entries;
        private long evictions;
        private int peakCached;
        private final LinkedHashMap<Integer, Boolean> lruOrder;

        private TierState(StrategySimProfile tier, int expectedObjects) {
            this.tier = tier;
            this.ttlMode = tier.consistencyMode() == StrategySimProfile.ConsistencyMode.TTL;
            this.ttlSec = tier.ttlMinutes() * 60.0;
            this.entries = new HashMap<>(expectedObjects * 2);
            // LRU-порядок: get/put обновляют позицию, при переполнении вытесняется старейший
            this.lruOrder = new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> eldest) {
                    if (size() > tier.capacityObjects()) {
                        Entry evicted = entries.get(eldest.getKey());
                        if (evicted != null) {
                            evicted.present = false;
                        }
                        evictions++;
                        return true;
                    }
                    return false;
                }
            };
        }

        /** Классификация исхода чтения без изменения состояния (чистая функция от текущего состояния). */
        private Outcome classify(Entry entry, double nowSec) {
            if (!entry.present) {
                return Outcome.MISS;
            }
            if (ttlMode) {
                if (nowSec >= entry.copyPlacedAtSec + ttlSec) {
                    return Outcome.MISS; // TTL истёк — нужна выборка
                }
                // Данные изменены после помещения копии → отдаётся устаревшая версия
                return entry.pendingWriteAtSec > entry.copyPlacedAtSec ? Outcome.STALE : Outcome.HIT;
            }
            if (entry.staleUntilSec > 0) {
                return nowSec < entry.staleUntilSec ? Outcome.STALE : Outcome.MISS; // окно прошло → инвалидация
            }
            return Outcome.HIT;
        }

        /** Заполнение уровня копией объекта (после промаха или из дальнего уровня). */
        private void fill(Entry entry, int object, double nowSec) {
            if (!entry.present) {
                lruOrder.put(object, Boolean.TRUE); // при переполнении вытеснит старейший
            }
            entry.present = true;
            entry.copyPlacedAtSec = nowSec;
            entry.pendingWriteAtSec = nowSec;
            entry.staleUntilSec = 0;
            peakCached = Math.max(peakCached, lruOrder.size());
        }

        /** Запись в источник устаревляет копию уровня по его механизму согласованности. */
        private void invalidate(Entry entry, double nowSec) {
            entry.pendingWriteAtSec = nowSec;
            if (ttlMode) {
                return; // TTL-модель: пурдж не выполняется, копия устаревает до истечения TTL
            }
            if (tier.propagationDelayMs() > 0) {
                // Копия остаётся отдаваемой, но устаревшей на окно распространения инвалидации
                entry.staleUntilSec = nowSec + tier.propagationDelayMs() / 1000.0;
            } else {
                // Локальный кэш приложения: мгновенная инвалидация
                entry.present = false;
                entry.staleUntilSec = 0;
            }
        }
    }

    private final CacheStrategyType type;
    private final LoadPattern loadPattern;
    private final SimParams params;

    public CacheSimulator(CacheStrategyType type, LoadPattern loadPattern, SimParams params) {
        this.type = type;
        this.loadPattern = loadPattern;
        this.params = params;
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
        double objectSizeKb = params.objectSizeKbOr();
        double objectBytes = objectSizeKb * 1024.0;

        ZipfTraceGenerator zipf = new ZipfTraceGenerator(objectCount, zipfS, params.seedOr());
        Random opRandom = new Random(params.seedOr() + 1);
        Random jitterRandom = new Random(params.seedOr() + 2);

        List<TierState> tiers = StrategySimProfile.forType(type).tiers().stream()
                .map(tier -> new TierState(tier, objectCount))
                .toList();
        TierState source = tiers.getLast(); // дальний уровень обращается к источнику данных

        double[] latencySamples = new double[traceLength];
        long hits = 0, staleHits = 0, misses = 0, localHits = 0, reads = 0, writes = 0;
        long serializationOps = 0, networkBytes = 0;
        double stalenessSumMin = 0.0;

        for (int i = 0; i < traceLength; i++) {
            double nowSec = i / rps;
            int object = zipf.nextObject();
            double latency;

            if (opRandom.nextDouble() < writeShare) {
                // ---- Запись: persist в источнике + трафик синхронизации узлов (2.3) ----
                writes++;
                latency = source.tier.writeLatencyMs();
                serializationOps++;
                for (TierState level : tiers) {
                    networkBytes += (long) level.tier.replicationBytesPerWrite();
                }
                for (TierState level : tiers) {
                    Entry entry = level.entries.get(object);
                    if (entry != null && entry.present) {
                        level.invalidate(entry, nowSec);
                    }
                }
            } else {
                // ---- Чтение: опрос уровней, затем учёт исхода ----
                reads++;
                ReadResult result = read(tiers, object, nowSec);
                if (result.servedBy() < 0) {
                    // Промах: выборка из источника (§1.1) — сериализация (C_cpu) и трафик
                    // «возврата к источнику» (C_net, §2.2)
                    misses++;
                    serializationOps += 2;
                    networkBytes += (long) objectBytes;
                } else {
                    if (result.stale()) {
                        // Устаревшая отдача (SWR-семантика, §2.3)
                        staleHits++;
                        stalenessSumMin += result.stalenessMin();
                    } else {
                        hits++;
                    }
                    if (tiers.get(result.servedBy()).tier.isLocal()) {
                        localHits++;
                    }
                }
                latency = result.latencyMs();
            }

            latencySamples[i] = jitter(latency, jitterRandom);
        }

        double[] sorted = SimulationResult.sorted(latencySamples);
        double avgResponse = Arrays.stream(sorted).average().orElse(0);
        double hitRate = reads == 0 ? 0.0 : (double) (hits + staleHits) / reads;
        double staleShare = reads == 0 ? 0.0 : (double) staleHits / reads;
        double avgStalenessMin = staleHits == 0 ? 0.0 : stalenessSumMin / staleHits;
        // Память: пиковое использование суммируется по уровням, загрузка бюджета — по худшему уровню
        double peakUsedMb = 0.0;
        double memoryUsagePercent = 0.0;
        double actualizationDelayMs = 0.0;
        long evictions = 0;
        for (TierState level : tiers) {
            double levelUsedMb = level.peakCached * objectSizeKb / 1024.0;
            peakUsedMb += levelUsedMb;
            memoryUsagePercent = Math.max(memoryUsagePercent,
                    Math.min(100.0, levelUsedMb / level.tier.memoryBudgetMb() * 100.0));
            // Окно актуализации: для TTL-уровней — сам TTL, для инвалидации — задержка распространения
            actualizationDelayMs = Math.max(actualizationDelayMs, level.ttlMode
                    ? level.tier.ttlMinutes() * 60_000.0
                    : level.tier.propagationDelayMs());
            evictions += level.evictions;
        }

        return new SimulationResult(
                traceLength, (int) reads, (int) writes, (int) hits, (int) staleHits, (int) misses,
                (int) localHits, (int) evictions,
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

    /**
     * Чтение объекта с последовательным опросом уровней от ближнего к дальнему.
     * Изменяет состояние уровней (создание копий, касание LRU, заполнение);
     * учёт счётчиков потока выполняет вызывающий код.
     */
    private static ReadResult read(List<TierState> tiers, int object, double nowSec) {
        double probeMs = 0.0;
        for (int depth = 0; depth < tiers.size(); depth++) {
            TierState level = tiers.get(depth);
            Entry entry = level.entries.computeIfAbsent(object, k -> new Entry());
            Outcome outcome = level.classify(entry, nowSec);
            // Обращение к уровню стоит его задержки при любом исходе
            probeMs += level.tier.hitLatencyMs();
            if (outcome == Outcome.MISS) {
                continue; // уровень пуст — опрашивается следующий
            }
            level.lruOrder.get(object); // касание LRU
            if (outcome == Outcome.HIT) {
                // Обратное заполнение: свежая копия дальнего уровня поднимается в ближние
                for (int nearer = 0; nearer < depth; nearer++) {
                    TierState target = tiers.get(nearer);
                    target.fill(target.entries.get(object), object, nowSec);
                }
                return new ReadResult(probeMs, depth, false, 0.0);
            }
            // Устаревшая отдача (SWR-семантика, §2.3); копия не поднимается в ближние уровни —
            // иначе устаревание пережило бы окно актуализации
            return new ReadResult(probeMs, depth, true, (nowSec - entry.pendingWriteAtSec) / 60.0);
        }
        // Промах на всех уровнях: выборка из источника и заполнение каждого уровня
        TierState source = tiers.getLast();
        for (TierState level : tiers) {
            level.fill(level.entries.get(object), object, nowSec);
        }
        return new ReadResult(
                probeMs + source.tier.backendFetchMs() + source.tier.routingMissExtraMs(),
                -1, false, 0.0);
    }

    private static double jitter(double base, Random random) {
        double jittered = base * (1.0 + JITTER_SIGMA * random.nextGaussian());
        return Math.max(0.05, jittered);
    }
}
