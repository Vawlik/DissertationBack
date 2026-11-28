package org.example.method;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Верификация AHP-взвешивания: собственный вектор, контроль согласованности CR.
 */
class AhpWeightsTest {

    @Test
    void единичнаяМатрица_равнозначныеАспекты() {
        AhpWeights.AhpResult result = AhpWeights.compute(AhpWeights.identity());
        assertEquals(1.0 / 3, result.aspectWeights()[0], 1e-9);
        assertEquals(1.0 / 3, result.aspectWeights()[1], 1e-9);
        assertEquals(1.0 / 3, result.aspectWeights()[2], 1e-9);
        assertEquals(3.0, result.lambdaMax(), 1e-6);
        assertEquals(0.0, result.consistencyRatio(), 1e-6);
        assertTrue(result.isConsistent());
    }

    @Test
    void классическийПримерСаати_известныеВеса() {
        // Пример из руководств по AHP: матрица [[1,3,5],[1/3,1,3],[1/5,1/3,1]]
        double[][] matrix = {
                {1, 3, 5},
                {1.0 / 3, 1, 3},
                {0.2, 1.0 / 3, 1}
        };
        AhpWeights.AhpResult result = AhpWeights.compute(matrix);
        // Главный собственный вектор ≈ [0.637, 0.258, 0.105], λmax ≈ 3.039, CR ≈ 0.033
        assertEquals(0.637, result.aspectWeights()[0], 0.01);
        assertEquals(0.258, result.aspectWeights()[1], 0.01);
        assertEquals(0.105, result.aspectWeights()[2], 0.01);
        assertTrue(result.consistencyRatio() < 0.1, "согласованная матрица должна проходить CR-контроль");
    }

    @Test
    void циклическиНесогласованнаяМатрица_отклоняется() {
        // A>B, B>C, но C>A — грубое противоречие суждений
        double[][] cyclic = {
                {1, 9, 1.0 / 9},
                {1.0 / 9, 1, 9},
                {9, 1.0 / 9, 1}
        };
        assertThrows(IllegalArgumentException.class, () -> AhpWeights.compute(cyclic),
                "CR ≥ 0.1 должен отклонять матрицу");
    }

    @Test
    void обратнаяСимметрия_нижнийТреугольникИгнорируется() {
        // a[j][i] всегда вычисляется как 1/a[i][j] по верхнему треугольнику
        double[][] raw = {
                {1, 3, 5},
                {2, 1, 3},      // a[1][0]=2 игнорируется → 1/3
                {0.2, 1.0 / 3, 1}
        };
        double[][] canonical = {
                {1, 3, 5},
                {1.0 / 3, 1, 3},
                {0.2, 1.0 / 3, 1}
        };
        AhpWeights.AhpResult fromRaw = AhpWeights.compute(raw);
        AhpWeights.AhpResult fromCanonical = AhpWeights.compute(canonical);
        assertEquals(fromCanonical.aspectWeights()[0], fromRaw.aspectWeights()[0], 1e-12);
    }

    @Test
    void распределениеПоЛистовымКритериям() {
        // Производительность делится поровну между latency и hitRate,
        // согласованность — поровну между величиной устаревания и частотой устаревших ответов
        double[] leaf = AhpWeights.leafWeights(new double[]{0.6, 0.3, 0.1});
        assertEquals(0.3, leaf[0], 1e-12);   // latency
        assertEquals(0.3, leaf[1], 1e-12);   // hitRate
        assertEquals(0.3, leaf[2], 1e-12);   // tco
        assertEquals(0.05, leaf[3], 1e-12);  // staleness
        assertEquals(0.05, leaf[4], 1e-12);  // staleShare
        assertEquals(1.0, java.util.Arrays.stream(leaf).sum(), 1e-12);
    }

    @Test
    void некорректнаяМатрица_отклоняется() {
        double[][] badSize = {{1, 1}, {1, 1}};
        assertThrows(IllegalArgumentException.class, () -> AhpWeights.compute(badSize));
        double[][] negative = {{1, -3, 5}, {1, 1, 3}, {1, 1, 1}};
        assertThrows(IllegalArgumentException.class, () -> AhpWeights.compute(negative));
    }
}
