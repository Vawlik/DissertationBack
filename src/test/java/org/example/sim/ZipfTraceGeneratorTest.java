package org.example.sim;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Верификация генератора трассы по распределению Ципфа — формула (2.2).
 */
class ZipfTraceGeneratorTest {

    @Test
    void детерминизм_тотЖеSeed_таЖеТрасса() {
        ZipfTraceGenerator g1 = new ZipfTraceGenerator(1000, 1.0, 42L);
        ZipfTraceGenerator g2 = new ZipfTraceGenerator(1000, 1.0, 42L);
        for (int i = 0; i < 1000; i++) {
            assertEquals(g1.nextObject(), g2.nextObject(), "трассы должны совпадать при одном seed");
        }
    }

    @Test
    void эмпирическиеЧастоты_соответствуютЦипфу() {
        int n = 100;
        double s = 1.0;
        ZipfTraceGenerator gen = new ZipfTraceGenerator(n, s, 7L);
        int samples = 200_000;
        Map<Integer, Integer> counts = new HashMap<>();
        for (int i = 0; i < samples; i++) {
            counts.merge(gen.nextObject(), 1, Integer::sum);
        }

        // Ранг 0 (индекс 0) соответствует rank=1 в (2.2): P(1) ≈ 1/H(100,1) ≈ 0.1928
        double empiricalTop = (double) counts.getOrDefault(0, 0) / samples;
        double expectedTop = gen.expectedProbability(1);
        assertTrue(Math.abs(empiricalTop - expectedTop) / expectedTop < 0.05,
                String.format("частота топ-ранга %.4f существенно отклоняется от теоретической %.4f",
                        empiricalTop, expectedTop));

        // 5-й ранг заметно реже первого (тяжёлый хвост)
        double empiricalRank5 = (double) counts.getOrDefault(4, 0) / samples;
        assertTrue(empiricalTop > 2 * empiricalRank5,
                "концентрация обращений на «горячих» объектах не воспроизводится");
    }

    @Test
    void идеальныйКэш_полнойЁмкости_покрываетВсеОбращения() {
        ZipfTraceGenerator gen = new ZipfTraceGenerator(500, 1.2, 1L);
        assertEquals(1.0, gen.idealHitRate(500), 1e-9);
        assertTrue(gen.idealHitRate(50) < gen.idealHitRate(100),
                "коэффициент попадания должен расти с ёмкостью");
    }
}
