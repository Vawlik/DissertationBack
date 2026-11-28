package org.example.method;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Анализ чувствительности и устойчивости рекомендаций методом Монте-Карло (§2.3).
 *
 * Веса критериев и параметры нагрузки задаются с неопределённостью, поэтому
 * входные веса подвергаются случайным возмущениям (±30% с перенормировкой).
 * Коэффициент устойчивости альтернативы — доля прогонов, в которых она остаётся
 * лучшей: если малое изменение веса радикально меняет ранжирование, решение
 * признаётся неустойчивым и рискованным для внедрения.
 *
 * Пересчёт выполняется по готовой матрице полезностей без повторного сбора
 * телеметрии — заявленная в §2.3 вычислительная эффективность метода.
 */
public final class MonteCarloStability {

    /** Относительный размах возмущения весов. */
    public static final double PERTURBATION = 0.3;
    public static final int DEFAULT_ITERATIONS = 500;

    private MonteCarloStability() {
    }

    /**
     * @param topsisTop1Share      имя → доля прогонов, где альтернатива лучшая по TOPSIS
     * @param weightedSumTop1Share имя → доля прогонов, где альтернатива лучшая по взвешенной сумме
     * @param iterations           число прогонов Монте-Карло
     */
    public record StabilityResult(Map<String, Double> topsisTop1Share,
                                  Map<String, Double> weightedSumTop1Share,
                                  int iterations) {
    }

    public static StabilityResult analyze(double[][] utilityMatrix, List<String> names,
                                          double[] baseWeights, int iterations, long seed) {
        if (names.size() != utilityMatrix.length) {
            throw new IllegalArgumentException("Число имён не совпадает с числом альтернатив");
        }
        Random random = new Random(seed);
        Map<String, Integer> topsisWins = new LinkedHashMap<>();
        Map<String, Integer> weightedSumWins = new LinkedHashMap<>();
        names.forEach(n -> {
            topsisWins.put(n, 0);
            weightedSumWins.put(n, 0);
        });

        for (int iter = 0; iter < iterations; iter++) {
            double[] perturbed = perturb(baseWeights, random);
            double[] closeness = TopsisAggregator.closeness(utilityMatrix, perturbed);
            double[] sums = WeightedSumAggregator.scores(utilityMatrix, perturbed);

            int topTopsis = argmax(closeness);
            int topSum = argmax(sums);
            topsisWins.merge(names.get(topTopsis), 1, Integer::sum);
            weightedSumWins.merge(names.get(topSum), 1, Integer::sum);
        }

        Map<String, Double> topsisShare = new LinkedHashMap<>();
        Map<String, Double> sumShare = new LinkedHashMap<>();
        for (String name : names) {
            topsisShare.put(name, (double) topsisWins.get(name) / iterations);
            sumShare.put(name, (double) weightedSumWins.get(name) / iterations);
        }
        return new StabilityResult(topsisShare, sumShare, iterations);
    }

    /** Мультипликативное возмущение весов в [1−δ, 1+δ] с перенормировкой Σ = 1. */
    static double[] perturb(double[] weights, Random random) {
        double[] perturbed = new double[weights.length];
        double sum = 0.0;
        for (int i = 0; i < weights.length; i++) {
            double factor = 1.0 - PERTURBATION + random.nextDouble() * 2 * PERTURBATION;
            perturbed[i] = weights[i] * factor;
            sum += perturbed[i];
        }
        for (int i = 0; i < perturbed.length; i++) {
            perturbed[i] /= sum;
        }
        return perturbed;
    }

    private static int argmax(double[] values) {
        int best = 0;
        for (int i = 1; i < values.length; i++) {
            if (values[i] > values[best]) {
                best = i;
            }
        }
        return best;
    }
}
