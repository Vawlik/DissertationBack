package org.example.method;

/**
 * Одномерные функции полезности u_j(x) ∈ [0,1] — приведение разнородных метрик
 * к безразмерному сопоставимому виду (элемент MAUT в гибридной схеме §2.1).
 *
 * В отличие от Z-score, функции полезности задаются на фиксированных опорных
 * точках и не зависят от состава сравниваемых альтернатив (что критично при
 * изменении набора архитектур), а их форма имеет содержательную интерпретацию.
 */
public final class ValueFunctions {

    /** Характерный масштаб латентности, мс: u = 1/e ≈ 0.37 при p95 = 100 мс. */
    public static final double LATENCY_SCALE_MS = 100.0;

    /** Коэффициент крутизны экспоненциального спада в предупреждающей зоне порога свежести. */
    public static final double STALENESS_ALPHA = 3.0;

    private ValueFunctions() {
    }

    /**
     * u_latency(p95) — экспоненциальное насыщение: u = e^(−p95/100).
     * При p95 → 0 полезность → 1; при p95 = 100 мс — 0.37; при 200 мс — 0.14.
     */
    public static double latency(double p95Ms) {
        return Math.exp(-p95Ms / LATENCY_SCALE_MS);
    }

    /** u_hitRate(h) — линейная: коэффициент попадания уже измерен в [0,1]. */
    public static double hitRate(double hitRate) {
        return clamp01(hitRate);
    }

    /**
     * u_tco(tco, tcoNoCache) — нормировка относительно сценария без кэша:
     * u = TCO_noCache / (TCO_noCache + TCO_cache). Семантика — «доля сэкономленной
     * стоимости»: u = 0.5 в точке безубыточности кэширования (2.6), u → 1 при нулевой
     * стоимости кэширующего слоя.
     */
    public static double tco(double tcoMonthly, double tcoNoCacheMonthly) {
        if (tcoNoCacheMonthly <= 0) {
            return 1.0;
        }
        return clamp01(tcoNoCacheMonthly / (tcoNoCacheMonthly + Math.max(0, tcoMonthly)));
    }

    /**
     * u_staleness(x; t) — кусочно-заданная функция свежести (развитие формулы (2.5)):
     * <ul>
     *   <li>x ≤ 0.8·t — штраф отсутствует, u = 1 (допустимый коридор);</li>
     *   <li>0.8·t &lt; x ≤ t — экспоненциальный спад u = e^(−α·(x−0.8t)/(0.2t))
     *       (предупреждающая зона, приближение к порогу наказывается заранее);</li>
     *   <li>x &gt; t — u = 0: альтернатива исключается некомпенсаторным фильтром
     *       независимо от остальных критериев (жёсткое ограничение задачи, §2.3).</li>
     * </ul>
     *
     * @param avgStalenessMin среднее устаревание, минут
     * @param thresholdMin    бизнес-порог свежести t, минут
     */
    public static double staleness(double avgStalenessMin, double thresholdMin) {
        double t = thresholdMin;
        if (avgStalenessMin <= 0.8 * t) {
            return 1.0;
        }
        if (avgStalenessMin > t) {
            return 0.0;
        }
        double zone = 0.2 * t;
        return Math.exp(-STALENESS_ALPHA * (avgStalenessMin - 0.8 * t) / zone);
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    /**
     * u_staleShare(s) — частота выдачи устаревших ответов (§1.2): линейная
     * функция u = 1 − s. Доля 0% → 1 (всегда свежие ответы), доля 100% → 0.
     * В отличие от величины устаревания ({@link #staleness}) работает мягко:
     * некомпенсаторный фильтр применяется только к бизнес-порогу возраста данных.
     */
    public static double staleShare(double staleShare) {
        return 1.0 - clamp01(staleShare);
    }
}
