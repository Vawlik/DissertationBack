package org.example.sim;

import java.util.Random;

/**
 * Генератор трассы запросов по распределению Ципфа — формула (2.2) магистерской:
 * <pre>
 *     P(r) = r^-s / Σ_{k=1..N} k^-s
 * </pre>
 * где r — ранг элемента по частоте обращений, s — параметр концентрации запросов,
 * N — общее число уникальных элементов.
 *
 * Реализация: предвычисленная интегральная функция распределения (CDF) с
 * инверсным сэмплированием через двоичный поиск. Детерминированность
 * обеспечивается фиксированным seed.
 */
public class ZipfTraceGenerator {

    private final int objectCount;
    private final double s;
    private final double[] cumulative;
    private final Random random;

    public ZipfTraceGenerator(int objectCount, double s, long seed) {
        if (objectCount <= 0) {
            throw new IllegalArgumentException("objectCount должен быть положительным");
        }
        if (s <= 0) {
            throw new IllegalArgumentException("параметр Ципфа s должен быть положительным");
        }
        this.objectCount = objectCount;
        this.s = s;
        this.random = new Random(seed);

        // H(N, s) = Σ k^-s — обобщённый гармонический ряд (нормирующий знаменатель (2.2))
        double[] pdf = new double[objectCount];
        double sum = 0.0;
        for (int r = 1; r <= objectCount; r++) {
            double p = Math.pow(r, -s);
            pdf[r - 1] = p;
            sum += p;
        }
        // Накопленные вероятности для инверсного сэмплирования
        this.cumulative = new double[objectCount];
        double acc = 0.0;
        for (int i = 0; i < objectCount; i++) {
            acc += pdf[i] / sum;
            cumulative[i] = acc;
        }
        cumulative[objectCount - 1] = 1.0; // защита от накопления погрешности
    }

    /** Ожидаемая вероятность обращения к объекту ранга r (1-based) — для тестов и верификации (2.2). */
    public double expectedProbability(int rank) {
        return Math.pow(rank, -s) / harmonic(objectCount, s);
    }

    /** Ожидаемый коэффициент попадания идеального кэша ёмкостью c объектов (сумма вероятностей топ-rank). */
    public double idealHitRate(int capacity) {
        return harmonic(Math.min(capacity, objectCount), s) / harmonic(objectCount, s);
    }

    /**
     * Сэмплирование ранга инверсией CDF (0-based индекс объекта).
     * Тяже́лый хвост Ципфа воспроизводит «20% контента = 80% трафика» (§2.2).
     */
    public int nextObject() {
        double u = random.nextDouble();
        int lo = 0, hi = cumulative.length - 1;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (cumulative[mid] < u) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private static double harmonic(int n, double s) {
        double h = 0.0;
        for (int k = 1; k <= n; k++) {
            h += Math.pow(k, -s);
        }
        return h;
    }
}
