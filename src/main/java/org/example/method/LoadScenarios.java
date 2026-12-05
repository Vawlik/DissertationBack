package org.example.method;

import org.example.model.LoadPattern;
import org.example.sim.CacheSimulator;
import org.example.sim.SimParams;

import java.util.ArrayList;
import java.util.List;

/**
 * План сценариев нагрузки для анализа устойчивости рекомендации (§2.3).
 * Параметры потока известны неточно, поэтому неопределённость каждого из трёх
 * параметров — показатель Ципфа s, доля записей, интенсивность потока — задаётся
 * тремя уровнями (−30%, номинал, +30%) относительно базового значения, а план
 * является полнофакторным 3³ = 27 сценариев: он покрывает и совместные изменения
 * параметров (эффекты взаимодействия), которые не видны при варьировании «по одному».
 * Все сценарии используют общий seed (метод общих случайных чисел) и отличаются
 * от базового прогона только параметрами потока; номинальный сценарий совпадает
 * с условиями основного прогона и переиспользует его результат.
 */
public final class LoadScenarios {

    /** Относительное отклонение крайних уровней от номинала — то же, что у весов критериев. */
    public static final double PERTURBATION = MonteCarloStability.PERTURBATION;

    /** Число уровней каждого параметра и общее число сценариев плана. */
    public static final int LEVELS = 3;
    public static final int SCENARIO_COUNT = LEVELS * LEVELS * LEVELS;

    /** Верхняя граница доли записей: доля — число из [0, 1]. */
    private static final double MAX_WRITE_SHARE = 1.0;

    private static final double[] LEVEL_FACTORS = {1.0 - PERTURBATION, 1.0, 1.0 + PERTURBATION};

    private LoadScenarios() {
    }

    /**
     * Параметры моделирования всех сценариев плана — с явно заданными эффективными
     * значениями (дефолты профиля разрешены до варьирования, поэтому номинальный
     * сценарий совпадает с базовым прогоном при любом способе задания исходных параметров).
     */
    public static List<SimParams> plan(LoadPattern pattern, SimParams base) {
        SimParams baseParams = base != null ? base : SimParams.defaults();
        double zipfS = CacheSimulator.effectiveZipfS(pattern, base);
        double writeShare = CacheSimulator.effectiveWriteShare(pattern, base);
        double rps = baseParams.assumedRpsOr();

        List<SimParams> scenarios = new ArrayList<>(SCENARIO_COUNT);
        for (double sFactor : LEVEL_FACTORS) {
            for (double writeFactor : LEVEL_FACTORS) {
                for (double rpsFactor : LEVEL_FACTORS) {
                    scenarios.add(new SimParams(
                            baseParams.objectCountOr(), baseParams.requestCountOr(),
                            zipfS * sFactor,
                            Math.min(MAX_WRITE_SHARE, writeShare * writeFactor),
                            rps * rpsFactor,
                            baseParams.objectSizeKbOr(), baseParams.seedOr()));
                }
            }
        }
        return scenarios;
    }
}
