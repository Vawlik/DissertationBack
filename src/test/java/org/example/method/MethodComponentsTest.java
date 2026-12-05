package org.example.method;

import org.example.model.CacheStrategyType;
import org.example.model.LoadPattern;
import org.example.sim.SimParams;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Проверки Парето-анализа, кросс-валидации ранжировок, Монте-Карло
 * и функций полезности.
 */
class MethodComponentsTest {

    // ---- ParetoAnalyzer ----

    @Test
    void paretoFrontExcludesDominatedAlternatives() {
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
    void dominationRequiresStrictSuperiorityInAtLeastOneCriterion() {
        double[] a = {0.5, 0.5, 0.5};
        double[] equal = {0.5, 0.5, 0.5};
        double[] better = {0.6, 0.5, 0.5};
        assertFalse(ParetoAnalyzer.dominates(a, equal), "равные альтернативы не доминируют друг друга");
        assertTrue(ParetoAnalyzer.dominates(better, a));
    }

    // ---- RankingAgreement ----

    @Test
    void identicalRankingsGiveFullAgreement() {
        RankingAgreement.Agreement a = RankingAgreement.compare(
                new String[]{"A", "B", "C"}, new String[]{"A", "B", "C"});
        assertTrue(a.top1Match());
        assertEquals(1.0, a.kendallTau(), 1e-9);
    }

    @Test
    void oppositeRankingsGiveTauMinusOne() {
        RankingAgreement.Agreement a = RankingAgreement.compare(
                new String[]{"A", "B", "C", "D"}, new String[]{"D", "C", "B", "A"});
        assertFalse(a.top1Match());
        assertEquals(-1.0, a.kendallTau(), 1e-9);
    }

    @Test
    void partialPermutationGivesTauOneThird() {
        // [A,B,C] vs [B,A,C]: пара AB расходится, AC и BC совпадают → τ = (2−1)/3
        RankingAgreement.Agreement a = RankingAgreement.compare(
                new String[]{"A", "B", "C"}, new String[]{"B", "A", "C"});
        assertFalse(a.top1Match());
        assertEquals(1.0 / 3, a.kendallTau(), 1e-9);
    }

    // ---- MonteCarloStability ----

    @Test
    void dominantAlternativeIsAbsolutelyStable() {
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
    void perturbationPreservesWeightSum() {
        double[] perturbed = MonteCarloStability.perturb(
                new double[]{0.4, 0.3, 0.2, 0.1}, new Random(5L));
        assertEquals(1.0, Arrays.stream(perturbed).sum(), 1e-9);
    }

    @Test
    void alternativeDominatingEveryLoadScenarioIsAbsolutelyStable() {
        // A превосходит B в обоих сценариях нагрузки — любые возмущения весов не меняют лидера
        double[][][] scenarios = {
                {{1.0, 0.9, 0.8, 0.7}, {0.3, 0.2, 0.4, 0.1}},
                {{0.7, 0.6, 0.9, 0.5}, {0.4, 0.2, 0.3, 0.1}}
        };
        MonteCarloStability.StabilityResult result = MonteCarloStability.analyze(
                scenarios, List.of("A", "B"), new double[]{0.25, 0.25, 0.25, 0.25}, 100, 42L);
        assertEquals(1.0, result.topsisTop1Share().get("A"), 1e-9);
        assertEquals(1.0, result.weightedSumTop1Share().get("A"), 1e-9);
        assertEquals(0.0, result.topsisTop1Share().get("B"), 1e-9);
    }

    @Test
    void loadSensitiveRecommendationWinsOnlyInFavourableScenarios() {
        // В первом сценарии доминирует A, во втором — B: устойчивость каждой ≈ 1/2
        double[][][] scenarios = {
                {{0.9, 0.9, 0.5, 0.5}, {0.5, 0.5, 0.4, 0.4}},
                {{0.5, 0.5, 0.4, 0.4}, {0.9, 0.9, 0.5, 0.5}}
        };
        MonteCarloStability.StabilityResult result = MonteCarloStability.analyze(
                scenarios, List.of("A", "B"), new double[]{0.25, 0.25, 0.25, 0.25}, 500, 42L);
        double a = result.topsisTop1Share().get("A");
        double b = result.topsisTop1Share().get("B");
        assertTrue(a > 0.35 && a < 0.65, "доля побед чувствительной к нагрузке альтернативы ≈ 1/2, факт: " + a);
        assertEquals(1.0, a + b, 1e-9, "в каждом прогоне побеждает ровно одна альтернатива");
        assertTrue(result.weightedSumTop1Share().get("A") > 0.35 && result.weightedSumTop1Share().get("A") < 0.65);
    }

    @Test
    void alternativeRejectedByFreshnessFilterInScenarioCannotWinThere() {
        // В первом сценарии доминирует A, во втором она исключена фильтром (строка null)
        double[][][] scenarios = {
                {{0.9, 0.9, 0.9, 0.9}, {0.1, 0.1, 0.1, 0.1}},
                {null, {0.1, 0.1, 0.1, 0.1}}
        };
        MonteCarloStability.StabilityResult result = MonteCarloStability.analyze(
                scenarios, List.of("A", "B"), new double[]{0.25, 0.25, 0.25, 0.25}, 500, 42L);
        double a = result.topsisTop1Share().get("A");
        assertTrue(a > 0.35 && a < 0.65, "A побеждает только там, где допустима, факт: " + a);
        assertEquals(1.0, a + result.topsisTop1Share().get("B"), 1e-9);
    }

    @Test
    void scenarioWithoutAdmissibleAlternativesProducesNoWinner() {
        double[][][] scenarios = {
                {null, null},
                {{0.9, 0.9, 0.5, 0.5}, {0.5, 0.5, 0.4, 0.4}}
        };
        MonteCarloStability.StabilityResult result = MonteCarloStability.analyze(
                scenarios, List.of("A", "B"), new double[]{0.25, 0.25, 0.25, 0.25}, 500, 42L);
        double a = result.topsisTop1Share().get("A");
        assertEquals(0.0, result.topsisTop1Share().get("B"), 1e-9);
        assertTrue(a > 0.35 && a < 0.65, "прогоны без допустимых альтернатив остаются без победителя: " + a);
    }

    @Test
    void scenarioRowsMustMatchAlternatives() {
        double[] weights = {0.25, 0.25, 0.25, 0.25};
        assertThrows(IllegalArgumentException.class, () -> MonteCarloStability.analyze(
                new double[][][]{{{1.0, 1.0, 1.0, 1.0}, {0.5, 0.5, 0.5, 0.5}}},
                List.of("A"), weights, 10, 1L));
        assertThrows(IllegalArgumentException.class, () -> MonteCarloStability.analyze(
                new double[][][]{}, List.of("A"), weights, 10, 1L));
    }

    // ---- LoadScenarios ----

    @Test
    void loadPlanIsFullFactorialWithNominalScenarioEqualToBaseRun() {
        List<SimParams> plan = LoadScenarios.plan(LoadPattern.READ_HEAVY, SimParams.defaults());

        assertEquals(27, LoadScenarios.SCENARIO_COUNT);
        assertEquals(LoadScenarios.SCENARIO_COUNT, plan.size());
        // Номинальный сценарий: дефолты профиля READ_HEAVY разрешены до варьирования
        SimParams nominal = plan.get(LoadScenarios.SCENARIO_COUNT / 2);
        assertEquals(0.8, nominal.zipfS(), 1e-12);
        assertEquals(0.10, nominal.writeShare(), 1e-12);
        assertEquals(200.0, nominal.assumedRps(), 1e-12);
        // Каждый параметр принимает три уровня (−30% / номинал / +30%), номинальный — в 9 сценариях
        assertEquals(3, distinctValues(plan, SimParams::zipfS));
        assertEquals(3, distinctValues(plan, SimParams::writeShare));
        assertEquals(3, distinctValues(plan, SimParams::assumedRps));
        assertEquals(9, plan.stream().filter(p -> p.zipfS() == 0.8).count());
        // Остальные параметры фиксированы — сценарии различаются только условиями потока
        assertTrue(plan.stream().allMatch(p -> p.objectCount() == 1_000 && p.requestCount() == 50_000
                && p.objectSizeKb() == 1.0 && p.seed() == 42L));
    }

    @Test
    void loadPlanHonoursExplicitBaseValuesAndBoundsWriteShare() {
        SimParams base = new SimParams(5_000, 10_000, 1.2, 0.9, 500.0, 4.0, 7L);
        List<SimParams> plan = LoadScenarios.plan(LoadPattern.WRITE_HEAVY, base);

        SimParams nominal = plan.get(LoadScenarios.SCENARIO_COUNT / 2);
        assertEquals(1.2, nominal.zipfS(), 1e-12);
        assertEquals(0.9, nominal.writeShare(), 1e-12);
        assertEquals(500.0, nominal.assumedRps(), 1e-12);
        assertEquals(1.2 * 1.3, plan.get(LoadScenarios.SCENARIO_COUNT - 1).zipfS(), 1e-12);
        assertEquals(500.0 * 0.7, plan.get(0).assumedRps(), 1e-9);
        assertTrue(plan.stream().allMatch(p -> p.writeShare() <= 1.0),
                "доля записей +30% не должна выходить за пределы [0, 1]");
        assertTrue(plan.stream().allMatch(p -> p.objectCount() == 5_000 && p.requestCount() == 10_000
                && p.objectSizeKb() == 4.0 && p.seed() == 7L));
    }

    private static <T> int distinctValues(List<SimParams> plan, Function<SimParams, T> extractor) {
        return (int) plan.stream().map(extractor).distinct().count();
    }

    // ---- Метаданные доменных перечислений ----

    @Test
    void archetypeAndProfileMetadataIsFilled() {
        // Описания архетипов и профилей нагрузки — содержательные строки
        // (используются в документации API и подсказках СППР), пустыми быть не должны
        for (CacheStrategyType type : CacheStrategyType.values()) {
            assertFalse(type.getDescription().isBlank(), "нет описания у " + type);
        }
        for (LoadPattern pattern : LoadPattern.values()) {
            assertFalse(pattern.getDescription().isBlank(), "нет описания у " + pattern);
        }
    }

    // ---- ValueFunctions ----

    @Test
    void latencyFunctionSaturatesExponentially() {
        assertEquals(1.0, ValueFunctions.latency(0.0), 1e-9);
        assertEquals(Math.E, 1.0 / ValueFunctions.latency(ValueFunctions.LATENCY_SCALE_MS), 1e-9);
        assertTrue(ValueFunctions.latency(10.0) > ValueFunctions.latency(50.0));
    }

    @Test
    void stalenessFunctionIsPiecewise() {
        double t = 5.0;
        assertEquals(1.0, ValueFunctions.staleness(3.0, t), 1e-9);      // x ≤ 0.8t
        assertEquals(0.0, ValueFunctions.staleness(5.5, t), 1e-9);      // x > t
        // середина предупреждающей зоны: u = e^(−3·0.5) ≈ 0.223
        assertEquals(Math.exp(-1.5), ValueFunctions.staleness(4.5, t), 1e-6);
    }

    @Test
    void tcoFunctionGivesHalfAtBreakEvenPoint() {
        // TCO_cache = TCO_no_cache → u = 0.5 (семантика «доля сэкономленной стоимости», 2.6)
        assertEquals(0.5, ValueFunctions.tco(100.0, 100.0), 1e-9);
        assertEquals(1.0, ValueFunctions.tco(0.0, 100.0), 1e-9);
    }

    @Test
    void staleShareFunctionIsLinear() {
        assertEquals(1.0, ValueFunctions.staleShare(0.0), 1e-9);
        assertEquals(0.0, ValueFunctions.staleShare(1.0), 1e-9);
        assertEquals(0.55, ValueFunctions.staleShare(0.45), 1e-9);
        // отрицательные/сверхединичные значения обрезаются в [0,1]
        assertEquals(1.0, ValueFunctions.staleShare(-0.2), 1e-9);
        assertEquals(0.0, ValueFunctions.staleShare(1.5), 1e-9);
    }
}
