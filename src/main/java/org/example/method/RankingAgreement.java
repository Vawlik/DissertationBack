package org.example.method;

import java.util.HashMap;
import java.util.Map;

/**
 * Кросс-валидация ранжировок, полученных двумя аппаратами скаляризации
 * (TOPSIS и взвешенная сумма MAUT): совпадение лучшей альтернативы и
 * ранговая корреляция Кендалла τ.
 */
public final class RankingAgreement {

    private RankingAgreement() {
    }

    /**
     * @param top1Match совпадают ли лучшие альтернативы двух ранжировок
     * @param kendallTau τ ∈ [−1, 1]: 1 — ранжировки идентичны, −1 — противоположны
     */
    public record Agreement(boolean top1Match, double kendallTau) {
        public String verdict() {
            if (top1Match && kendallTau > 0.8) {
                return "Ранжировки TOPSIS и взвешенной суммы совпадают — рекомендация устойчива к выбору аппарата";
            }
            if (top1Match) {
                return "Лучшая альтернатива совпадает, порядок частично расходится";
            }
            return "Ранжировки расходятся — решение чувствительно к выбору аппарата скаляризации";
        }
    }

    /**
     * @param rankingA ранжировка TOPSIS (имена альтернатив, лучший первый)
     * @param rankingB ранжировка взвешенной суммы (лучший первый)
     */
    public static Agreement compare(String[] rankingA, String[] rankingB) {
        if (rankingA == null || rankingB == null
                || rankingA.length == 0 || rankingA.length != rankingB.length) {
            throw new IllegalArgumentException("Ранжировки должны быть непустыми и одинаковой длины");
        }
        boolean top1Match = rankingA[0].equals(rankingB[0]);

        Map<String, Integer> rankB = new HashMap<>();
        for (int i = 0; i < rankingB.length; i++) {
            rankB.put(rankingB[i], i);
        }

        int n = rankingA.length;
        int pairs = n * (n - 1) / 2;
        int concordant = 0;
        int discordant = 0;
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                int cmpB = Integer.compare(rankB.get(rankingA[i]), rankB.get(rankingA[j]));
                if (cmpB < 0) {
                    concordant++; // порядок совпал с rankingA
                } else if (cmpB > 0) {
                    discordant++;
                }
            }
        }
        double tau = pairs == 0 ? 1.0 : (double) (concordant - discordant) / pairs;
        return new Agreement(top1Match, tau);
    }
}
