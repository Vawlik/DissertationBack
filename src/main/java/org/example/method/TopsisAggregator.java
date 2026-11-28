package org.example.method;

/**
 * Основной агрегатор многокритериальной модели — метод TOPSIS
 * ( Technique for Order Preference by Similarity to Ideal Solution, Hwang &amp; Yoon, 1981).
 *
 * Альтернатива ранжируется по коэффициенту близости C_i ∈ [0,1] к идеальному
 * решению: C_i = D⁻ / (D⁺ + D⁻), где D⁺/D⁻ — евклидовы расстояния до идеального
 * и антиидеального векторов взвешенной нормализованной матрицы. Геометрическая
 * интерпретация и вычислительная простота обеспечивают интеграцию в СППР (§2.1).
 *
 * Все листовые критерии — «выгоды» (больше = лучше), поскольку исходные метрики
 * предварительно приведены к полезностям u_j(x) ∈ [0,1] ({@link ValueFunctions}).
 */
public final class TopsisAggregator {

    private TopsisAggregator() {
    }

    /**
     * Коэффициенты близости к идеальному решению.
     *
     * @param utilityMatrix матрица полезностей [альтернатива][критерий], значения ∈ [0,1]
     * @param weights       веса листовых критериев, Σ = 1
     * @return массив C_i по альтернатив в порядке входной матрицы
     */
    public static double[] closeness(double[][] utilityMatrix, double[] weights) {
        validateInput(utilityMatrix, weights);
        int m = utilityMatrix.length;
        int k = weights.length;

        // 1. Векторная нормализация: r_ij = x_ij / sqrt(Σ_i x_ij²)
        double[][] normalized = new double[m][k];
        for (int j = 0; j < k; j++) {
            double sumSquares = 0.0;
            for (int i = 0; i < m; i++) {
                sumSquares += utilityMatrix[i][j] * utilityMatrix[i][j];
            }
            double norm = Math.sqrt(sumSquares);
            for (int i = 0; i < m; i++) {
                normalized[i][j] = norm > 0 ? utilityMatrix[i][j] / norm : 0.0;
            }
        }

        // 2. Взвешенная нормализованная матрица: v_ij = w_j · r_ij
        double[][] weighted = new double[m][k];
        for (int i = 0; i < m; i++) {
            for (int j = 0; j < k; j++) {
                weighted[i][j] = weights[j] * normalized[i][j];
            }
        }

        // 3. Идеальный и антиидеальный векторы (критерии-выгоды)
        double[] ideal = new double[k];
        double[] antiIdeal = new double[k];
        for (int j = 0; j < k; j++) {
            double max = Double.NEGATIVE_INFINITY;
            double min = Double.POSITIVE_INFINITY;
            for (int i = 0; i < m; i++) {
                max = Math.max(max, weighted[i][j]);
                min = Math.min(min, weighted[i][j]);
            }
            ideal[j] = max;
            antiIdeal[j] = min;
        }

        // 4. Евклидовы расстояния и коэффициент близости
        double[] closeness = new double[m];
        for (int i = 0; i < m; i++) {
            double dPlus = 0.0;
            double dMinus = 0.0;
            for (int j = 0; j < k; j++) {
                double dp = weighted[i][j] - ideal[j];
                double dm = weighted[i][j] - antiIdeal[j];
                dPlus += dp * dp;
                dMinus += dm * dm;
            }
            dPlus = Math.sqrt(dPlus);
            dMinus = Math.sqrt(dMinus);
            closeness[i] = (dPlus + dMinus) > 0 ? dMinus / (dPlus + dMinus) : 0.0;
        }
        return closeness;
    }

    private static void validateInput(double[][] utilityMatrix, double[] weights) {
        if (utilityMatrix == null || utilityMatrix.length == 0) {
            throw new IllegalArgumentException("Матрица полезностей пуста");
        }
        int k = weights.length;
        for (double[] row : utilityMatrix) {
            if (row.length != k) {
                throw new IllegalArgumentException("Число критериев матрицы и вектора весов не совпадает");
            }
        }
        double sum = 0.0;
        for (double w : weights) {
            if (w < 0 || !Double.isFinite(w)) {
                throw new IllegalArgumentException("Веса критериев должны быть неотрицательными");
            }
            sum += w;
        }
        if (sum <= 0) {
            throw new IllegalArgumentException("Сумма весов критериев должна быть положительной");
        }
    }
}
