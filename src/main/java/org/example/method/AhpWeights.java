package org.example.method;

import java.util.Arrays;

/**
 * Определение весовых коэффициентов критериев методом анализа иерархий (AHP, Саати).
 *
 * Иерархия (§2.1 магистерской): цель → три аспекта критериев из §1.2
 * [производительность, экономическая эффективность, согласованность] → листовые
 * критерии. ЛПР выполняет парные сравнения только на уровне аспектов (матрица 3×3,
 * шкала Саати 1–9); внутри аспекта вес делится поровну между листовыми критериями —
 * документированное допущение модели.
 *
 * Веса — компоненты главного собственного вектора матрицы парных сравнений;
 * согласованность суждений контролируется индексом CR (требование CR < 0.1).
 */
public final class AhpWeights {

    /** Случайный индекс согласованности RI для n=3 (табличное значение Саати). */
    private static final double RI_N3 = 0.58;
    private static final double CR_THRESHOLD = 0.1;
    private static final int MAX_ITERATIONS = 200;
    private static final double EPSILON = 1e-12;

    private AhpWeights() {
    }

    /**
     * Результат обработки матрицы парных сравнений.
     *
     * @param aspectWeights    веса аспектов [производительность, экономика, согласованность], Σ=1
     * @param lambdaMax        максимальное собственное число матрицы
     * @param consistencyRatio индекс согласованности CR
     */
    public record AhpResult(double[] aspectWeights, double lambdaMax, double consistencyRatio) {
        public boolean isConsistent() {
            return consistencyRatio < CR_THRESHOLD;
        }
    }

    /**
     * Вычисление весов по матрице парных сравнений 3×3 (шкала Саати).
     *
     * @param matrix матрица a[i][j] — во сколько раз аспект i важнее аспекта j
     * @return веса аспектов и метрики согласованности
     * @throws IllegalArgumentException если матрица некорректна или несогласованна (CR ≥ 0.1)
     */
    public static AhpResult compute(double[][] matrix) {
        validate(matrix);
        double[][] a = normalizeReciprocity(matrix);
        int n = a.length;

        // Степенные итерации для главного собственного вектора
        double[] v = new double[n];
        Arrays.fill(v, 1.0 / n);
        double lambdaMax = n;
        for (int iter = 0; iter < MAX_ITERATIONS; iter++) {
            double[] next = multiply(a, v);
            double norm = Arrays.stream(next).sum();
            if (norm <= 0) {
                throw new IllegalArgumentException("Матрица парных сравнений вырождена");
            }
            for (int i = 0; i < n; i++) {
                next[i] /= norm;
            }
            double delta = 0.0;
            for (int i = 0; i < n; i++) {
                delta = Math.max(delta, Math.abs(next[i] - v[i]));
            }
            v = next;
            if (delta < EPSILON) {
                break;
            }
        }
        // λmax = среднее отношение компонент (A·v)_i / v_i
        double[] av = multiply(a, v);
        lambdaMax = 0.0;
        for (int i = 0; i < n; i++) {
            lambdaMax += (v[i] > 0 ? av[i] / v[i] : n);
        }
        lambdaMax /= n;

        double ci = (lambdaMax - n) / (n - 1);
        double cr = ci / RI_N3;

        AhpResult result = new AhpResult(v, lambdaMax, cr);
        if (!result.isConsistent()) {
            throw new IllegalArgumentException(String.format(
                    "Матрица парных сравнений несогласованна: CR = %.3f ≥ 0.1. "
                            + "Пересмотрите парные сравнения аспектов.", cr));
        }
        return result;
    }

    /**
     * Распределение весов аспектов по листовым критериям в фиксированном порядке:
     * [p95-latency, hitRate, TCO, staleness, staleShare]. Производительность делится
     * поровну между latency и hitRate; согласованность — поровну между величиной
     * устаревания и частотой устаревших ответов (оба критерия из §1.2); экономика
     * имеет один критерий.
     */
    public static double[] leafWeights(double[] aspectWeights) {
        double wPerf = aspectWeights[0];
        double wEcon = aspectWeights[1];
        double wCons = aspectWeights[2];
        return new double[]{wPerf / 2.0, wPerf / 2.0, wEcon, wCons / 2.0, wCons / 2.0};
    }

    /** Единичная матрица — аспекты равнозначны. */
    public static double[][] identity() {
        return new double[][]{
                {1, 1, 1},
                {1, 1, 1},
                {1, 1, 1}
        };
    }

    private static void validate(double[][] matrix) {
        if (matrix == null || matrix.length != 3
                || Arrays.stream(matrix).anyMatch(row -> row == null || row.length != 3)) {
            throw new IllegalArgumentException("Матрица парных сравнений должна быть размером 3×3");
        }
        for (double[] row : matrix) {
            for (double v : row) {
                if (v <= 0 || !Double.isFinite(v) || v > 9.0) {
                    throw new IllegalArgumentException(
                            "Элементы матрицы должны быть положительными числами шкалы Саати (1/9 … 9)");
                }
            }
        }
    }

    /** Обеспечение обратной симметричности: верхний треугольник — авторитетный, a[j][i] := 1/a[i][j]. */
    private static double[][] normalizeReciprocity(double[][] matrix) {
        double[][] a = new double[3][3];
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                if (i == j) {
                    a[i][j] = 1.0;
                } else if (i < j) {
                    a[i][j] = matrix[i][j];
                    a[j][i] = 1.0 / matrix[i][j];
                }
            }
        }
        return a;
    }

    private static double[] multiply(double[][] a, double[] v) {
        double[] result = new double[v.length];
        for (int i = 0; i < a.length; i++) {
            double sum = 0.0;
            for (int j = 0; j < v.length; j++) {
                sum += a[i][j] * v[j];
            }
            result[i] = sum;
        }
        return result;
    }
}
