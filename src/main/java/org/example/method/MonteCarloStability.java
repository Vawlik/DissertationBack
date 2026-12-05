package org.example.method;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.stream.IntStream;

/**
 * Анализ чувствительности и устойчивости рекомендаций методом Монте-Карло (§2.3).
 * Веса критериев и параметры нагрузки известны с неопределённостью, поэтому
 * в каждом прогоне они варьируются совместно: сценарий нагрузки выбирается
 * случайно из плана {@link LoadScenarios}, а веса подвергаются мультипликативному
 * возмущению (±30% с перенормировкой). Коэффициент устойчивости альтернативы —
 * доля прогонов, в которых она остаётся лучшей: если малое изменение весов или
 * условий эксплуатации радикально меняет ранжирование, решение признаётся
 * неустойчивым и рискованным для внедрения.
 * Пересчёт выполняется по готовым матрицам полезностей сценариев без повторного
 * сбора телеметрии в каждом прогоне — заявленная в §2.3 вычислительная
 * эффективность метода: моделирование выполняется один раз на сценарий плана.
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

    /** Анализ устойчивости в неизменных условиях: одна матрица полезностей, варьируются только веса. */
    public static StabilityResult analyze(double[][] utilityMatrix, List<String> names,
                                          double[] baseWeights, int iterations, long seed) {
        return analyze(new double[][][]{utilityMatrix}, names, baseWeights, iterations, seed);
    }

    /**
     * Анализ устойчивости по сценариям нагрузки.
     *
     * @param scenarioMatrices матрицы полезностей [сценарий][альтернатива][критерий], значения ∈ [0,1];
     *                         строка {@code null} — альтернатива исключена некомпенсаторным
     *                         фильтром свежести в этом сценарии и в нём не участвует
     * @param names            имена альтернатив в порядке строк матриц
     * @param baseWeights      базовые веса листовых критериев, Σ = 1
     * @param iterations       число прогонов Монте-Карло
     * @param seed             база генератора случайных чисел (воспроизводимость)
     * @return доли победителей по каждой альтернативе; сумма долей меньше 1, если в части
     *         прогонов сценарий не содержал ни одной допустимой альтернативы
     */
    public static StabilityResult analyze(double[][][] scenarioMatrices, List<String> names,
                                          double[] baseWeights, int iterations, long seed) {
        if (scenarioMatrices.length == 0) {
            throw new IllegalArgumentException("Не задано ни одного сценария нагрузки");
        }
        if (iterations <= 0) {
            throw new IllegalArgumentException("Число прогонов Монте-Карло должно быть положительным");
        }
        // По каждому сценарию заранее отбираются допустимые альтернативы: компактная матрица
        // полезностей и соответствие «строка → индекс альтернативы»
        int scenarioCount = scenarioMatrices.length;
        double[][][] admissible = new double[scenarioCount][][];
        int[][] alternativeOfRow = new int[scenarioCount][];
        for (int s = 0; s < scenarioCount; s++) {
            double[][] scenario = scenarioMatrices[s];
            if (scenario.length != names.size()) {
                throw new IllegalArgumentException("Число строк сценария не совпадает с числом альтернатив");
            }
            admissible[s] = Arrays.stream(scenario).filter(Objects::nonNull).toArray(double[][]::new);
            alternativeOfRow[s] = IntStream.range(0, scenario.length)
                    .filter(i -> scenario[i] != null).toArray();
        }

        Random random = new Random(seed);
        Map<String, Integer> topsisWins = new LinkedHashMap<>();
        Map<String, Integer> weightedSumWins = new LinkedHashMap<>();
        names.forEach(n -> {
            topsisWins.put(n, 0);
            weightedSumWins.put(n, 0);
        });

        for (int iter = 0; iter < iterations; iter++) {
            // Один сценарий не разыгрывается: генератор расходуется только на веса
            int scenario = scenarioCount > 1 ? random.nextInt(scenarioCount) : 0;
            double[] perturbed = perturb(baseWeights, random);

            double[][] matrix = admissible[scenario];
            if (matrix.length == 0) {
                continue; // в сценарии нет допустимых альтернатив — победитель не фиксируется
            }
            recordWin(names, alternativeOfRow[scenario],
                    TopsisAggregator.closeness(matrix, perturbed), topsisWins);
            recordWin(names, alternativeOfRow[scenario],
                    WeightedSumAggregator.scores(matrix, perturbed), weightedSumWins);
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

    /** Зачёт победы альтернативы с максимальной оценкой (при равенстве — первая в порядке строк). */
    private static void recordWin(List<String> names, int[] alternativeOfRow, double[] scores,
                                  Map<String, Integer> wins) {
        int best = 0;
        for (int row = 1; row < scores.length; row++) {
            if (scores[row] > scores[best]) {
                best = row;
            }
        }
        wins.merge(names.get(alternativeOfRow[best]), 1, Integer::sum);
    }
}
