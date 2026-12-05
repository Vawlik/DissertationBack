package org.example.method;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Формирование множества Парето-оптимальных конфигураций (§2.3 магистерской).
 * Альтернатива недоминируема, если ни одна другая не превосходит её одновременно
 * по всем трём агрегатам аспектов (U_perf, U_econ, U_cons), превосходя хотя бы
 * по одному. Доминируемые альтернативы исключаются из дальнейшей скаляризации
 * как заведомо худшие компромиссы.
 */
public final class ParetoAnalyzer {

    private ParetoAnalyzer() {
    }

    /**
     * @param aspectUtils имя альтернативы → вектор [U_perf, U_econ, U_cons] (максимизируются)
     * @return имена недоминируемых альтернатив
     */
    public static Set<String> nonDominated(Map<String, double[]> aspectUtils) {
        Set<String> front = new LinkedHashSet<>();
        for (var candidate : aspectUtils.entrySet()) {
            boolean dominated = false;
            for (var other : aspectUtils.entrySet()) {
                if (other.getKey().equals(candidate.getKey())) {
                    continue;
                }
                if (dominates(other.getValue(), candidate.getValue())) {
                    dominated = true;
                    break;
                }
            }
            if (!dominated) {
                front.add(candidate.getKey());
            }
        }
        return front;
    }

    /** Альтернатива {@code a} доминирует {@code b}, если {@code a ≥ b} по всем координатам и {@code a > b} хотя бы по одной. */
    static boolean dominates(double[] a, double[] b) {
        boolean strictlyBetter = false;
        for (int i = 0; i < a.length; i++) {
            if (a[i] < b[i]) {
                return false;
            }
            if (a[i] > b[i]) {
                strictlyBetter = true;
            }
        }
        return strictlyBetter;
    }
}
