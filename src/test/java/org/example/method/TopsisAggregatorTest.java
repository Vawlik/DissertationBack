package org.example.method;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Верификация скаляризации TOPSIS на учебных примерах с ручным расчётом.
 */
class TopsisAggregatorTest {

    @Test
    void dominantAlternativeHasClosenessOne() {
        // A строго доминирует B по обоим критериям → C_A = 1, C_B = 0
        double[][] u = {
                {1.0, 1.0},
                {0.5, 0.5}
        };
        double[] w = {0.5, 0.5};
        double[] closeness = TopsisAggregator.closeness(u, w);
        assertEquals(1.0, closeness[0], 1e-9);
        assertEquals(0.0, closeness[1], 1e-9);
    }

    @Test
    void contrastingAlternativesHaveEqualCloseness() {
        // A = (1,0), B = (0,1): симметричный случай — оба на равном удалении от идеала,
        // C_i = 0.5 (D⁺ = D⁻ = 0.5 по каждому)
        double[][] u = {
                {1.0, 0.0},
                {0.0, 1.0}
        };
        double[] w = {0.5, 0.5};
        double[] closeness = TopsisAggregator.closeness(u, w);
        assertEquals(closeness[0], closeness[1], 1e-9);
        assertEquals(0.5, closeness[0], 1e-9);
    }

    @Test
    void criterionWeightDeterminesWinner() {
        double[][] u = {
                {1.0, 0.0},   // A: силён по критерию 0
                {0.0, 1.0}    // B: силён по критерию 1
        };
        double[] perfHeavy = {0.9, 0.1};
        double[] closenessPerf = TopsisAggregator.closeness(u, perfHeavy);
        assertTrue(closenessPerf[0] > closenessPerf[1], "при весе на критерий 0 должна выигрывать A");

        double[] altHeavy = {0.1, 0.9};
        double[] closenessAlt = TopsisAggregator.closeness(u, altHeavy);
        assertTrue(closenessAlt[1] > closenessAlt[0], "при весе на критерий 1 должна выигрывать B");
    }

    @Test
    void closenessCoefficientsLieWithinUnitInterval() {
        double[][] u = {
                {0.9, 0.1, 0.5},
                {0.3, 0.8, 0.2},
                {0.5, 0.5, 0.7},
                {0.1, 0.2, 0.9}
        };
        double[] w = {0.3, 0.4, 0.3};
        double[] closeness = TopsisAggregator.closeness(u, w);
        for (double c : closeness) {
            assertTrue(c >= 0.0 && c <= 1.0, "C_i должно лежать в [0,1]");
        }
    }
}
