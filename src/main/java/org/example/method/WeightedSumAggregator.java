package org.example.method;

/**
 * Классическая агрегированная функция ценности MAUT — взвешенная сумма
 * нормализованных полезностей, формула (2.1) магистерской:
 * <pre>
 *     U(A_i) = Σ_j w_j · u_j(x_ij)
 * </pre>
 * Используется как перекрёстная проверка ранжирования TOPSIS: совпадение
 * ранжировок двух аппаратов скаляризации подтверждает устойчивость рекомендации
 * к выбору метода агрегации (результат кросс-валидации в отчёте СППР).
 */
public final class WeightedSumAggregator {

    private WeightedSumAggregator() {
    }

    /**
     * @param utilityMatrix матрица полезностей [альтернатива][критерий]
     * @param weights       веса листовых критериев (Σ = 1 не обязательна — шкала относительная)
     * @return U(A_i) по альтернативам в порядке входной матрицы
     */
    public static double[] scores(double[][] utilityMatrix, double[] weights) {
        if (utilityMatrix == null || utilityMatrix.length == 0) {
            throw new IllegalArgumentException("Матрица полезностей пуста");
        }
        double[] scores = new double[utilityMatrix.length];
        for (int i = 0; i < utilityMatrix.length; i++) {
            if (utilityMatrix[i].length != weights.length) {
                throw new IllegalArgumentException("Число критериев матрицы и вектора весов не совпадает");
            }
            double sum = 0.0;
            for (int j = 0; j < weights.length; j++) {
                sum += weights[j] * utilityMatrix[i][j];
            }
            scores[i] = sum;
        }
        return scores;
    }
}
