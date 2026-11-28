package org.example.method;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Проверки Парето-анализа, кросс-валидации ранжировок, Монте-Карло
 * и функций полезности.
 */
class MethodComponentsTest {

    // ---- ParetoAnalyzer ----

    @Test
    void паретоФронт_доминируемые_исключаются() {
        Map<String, double[]> points = new LinkedHashMap<>();
        points.put("A", new double[]{0.9, 0.2, 0.5});  // недоминируема
        points.put("B", new double[]{0.2, 0.9, 0.5});  // недоминируема
        points.put("C", new double[]{0.1, 0.1, 0.4});  // доминируется обеими
        points.put("D", new double[]{0.5, 0.1, 0.5});  // доминируется A
        Set<String> front = ParetoAnalyzer.nonDominated(points);
        assertEquals(Set.of("A", "B"), front);
        assertFalse(front.contains("C"));
    }

    @Test
    void доминирование_требуетСтрогогоПревосходстваХотяБыПоОдномуКритерию() {
        double[] a = {0.5, 0.5, 0.5};
        double[] equal = {0.5, 0.5, 0.5};
        double[] better = {0.6, 0.5, 0.5};
        assertFalse(ParetoAnalyzer.dominates(a, equal), "равные альтернативы не доминируют друг друга");
        assertTrue(ParetoAnalyzer.dominates(better, a));
    }

    // ---- RankingAgreement ----

    @Test
    void идентичныеРанжировки_полноеСогласие() {
        RankingAgreement.Agreement a = RankingAgreement.compare(
                new String[]{"A", "B", "C"}, new String[]{"A", "B", "C"});
        assertTrue(a.top1Match());
        assertEquals(1.0, a.kendallTau(), 1e-9);
    }

    @Test
    void противоположныеРанжировки_тауМинусЕдиница() {
        RankingAgreement.Agreement a = RankingAgreement.compare(
                new String[]{"A", "B", "C", "D"}, new String[]{"D", "C", "B", "A"});
        assertFalse(a.top1Match());
        assertEquals(-1.0, a.kendallTau(), 1e-9);
    }

    @Test
    void частичнаяПерестановка_тауОднаТреть() {
        // [A,B,C] vs [B,A,C]: пара AB расходится, AC и BC совпадают → τ = (2−1)/3
        RankingAgreement.Agreement a = RankingAgreement.compare(
                new String[]{"A", "B", "C"}, new String[]{"B", "A", "C"});
        assertFalse(a.top1Match());
        assertEquals(1.0 / 3, a.kendallTau(), 1e-9);
    }

    // ---- MonteCarloStability ----

    @Test
    void доминирующаяАльтернатива_абсолютноУстойчива() {
        double[][] u = {
                {1.0, 1.0, 1.0, 1.0},
                {0.3, 0.2, 0.4, 0.1}
        };
        MonteCarloStability.StabilityResult result = MonteCarloStability.analyze(
                u, List.of("A", "B"), new double[]{0.25, 0.25, 0.25, 0.25}, 100, 42L);
        assertEquals(1.0, result.topsisTop1Share().get("A"), 1e-9);
        assertEquals(1.0, result.weightedSumTop1Share().get("A"), 1e-9);
    }

    @Test
    void возмущение_сохраняетСуммуВесов() {
        double[] perturbed = MonteCarloStability.perturb(
                new double[]{0.4, 0.3, 0.2, 0.1}, new java.util.Random(5L));
        assertEquals(1.0, java.util.Arrays.stream(perturbed).sum(), 1e-9);
    }

    // ---- ValueFunctions ----

    @Test
    void функцияЛатентности_экспоненциальноеНасыщение() {
        assertEquals(1.0, ValueFunctions.latency(0.0), 1e-9);
        assertEquals(Math.E, 1.0 / ValueFunctions.latency(ValueFunctions.LATENCY_SCALE_MS), 1e-9);
        assertTrue(ValueFunctions.latency(10.0) > ValueFunctions.latency(50.0));
    }

    @Test
    void функцияСвежести_кусочная() {
        double t = 5.0;
        assertEquals(1.0, ValueFunctions.staleness(3.0, t), 1e-9);      // x ≤ 0.8t
        assertEquals(0.0, ValueFunctions.staleness(5.5, t), 1e-9);      // x > t
        // середина предупреждающей зоны: u = e^(−3·0.5) ≈ 0.223
        assertEquals(Math.exp(-1.5), ValueFunctions.staleness(4.5, t), 1e-6);
    }

    @Test
    void функцияТсо_точкаБезубыточностиДаетПоловину() {
        // TCO_cache = TCO_no_cache → u = 0.5 (семантика «доля сэкономленной стоимости», 2.6)
        assertEquals(0.5, ValueFunctions.tco(100.0, 100.0), 1e-9);
        assertEquals(1.0, ValueFunctions.tco(0.0, 100.0), 1e-9);
    }

    @Test
    void функцияЧастотыУстаревшихОтветов_линейная() {
        assertEquals(1.0, ValueFunctions.staleShare(0.0), 1e-9);
        assertEquals(0.0, ValueFunctions.staleShare(1.0), 1e-9);
        assertEquals(0.55, ValueFunctions.staleShare(0.45), 1e-9);
        // отрицательные/сверхединичные значения обрезаются в [0,1]
        assertEquals(1.0, ValueFunctions.staleShare(-0.2), 1e-9);
        assertEquals(0.0, ValueFunctions.staleShare(1.5), 1e-9);
    }
}
