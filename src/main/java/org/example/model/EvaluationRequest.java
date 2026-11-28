package org.example.model;

import org.example.sim.SimParams;

import java.util.List;

/**
 * Запрос на многокритериальную оценку архитектур кэширования.
 *
 * ahpMatrix — матрица парных сравнений трёх аспектов (§1.2) в шкале Саати,
 * порядок строк/столбцов: [производительность, экономика, согласованность];
 * null → единичная матрица (аспекты равнозначны).
 *
 * maxAllowedStalenessMin — бизнес-порог свежести данных (некомпенсаторное
 * ограничение задачи, §2.3): архитектуры со средним устареванием выше порога
 * исключаются из ранжирования.
 */
public record EvaluationRequest(
        List<Long> strategyIds,
        LoadPattern loadPattern,
        SimParams simParams,
        double[][] ahpMatrix,
        TcoPrices tcoPrices,
        Double maxAllowedStalenessMin
) {}
