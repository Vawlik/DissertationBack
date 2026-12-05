package org.example.model;

import org.example.sim.SimParams;

import java.util.List;

/**
 * Запрос на многокритериальную оценку архитектур кэширования.
 * <ul>
 *   <li>{@code ahpMatrix} — матрица парных сравнений трёх аспектов (§1.2) в шкале Саати,
 *       порядок строк/столбцов: [производительность, экономика, согласованность];
 *       {@code null} → единичная матрица (аспекты равнозначны);</li>
 *   <li>{@code maxAllowedStalenessMin} — бизнес-порог свежести данных (некомпенсаторное
 *       ограничение задачи, §2.3): архитектуры со средним устареванием выше порога
 *       исключаются из ранжирования.</li>
 * </ul>
 *
 * @param strategyIds           идентификаторы сравниваемых архитектур
 * @param loadPattern           профиль нагрузки имитационной модели
 * @param simParams             параметры моделирования ({@code null} — значения по умолчанию)
 * @param ahpMatrix             матрица парных сравнений аспектов 3×3
 * @param tcoPrices             расценки для TCO ({@code null} — типовые)
 * @param maxAllowedStalenessMin бизнес-порог свежести, минут
 */
public record EvaluationRequest(
        List<Long> strategyIds,
        LoadPattern loadPattern,
        SimParams simParams,
        double[][] ahpMatrix,
        TcoPrices tcoPrices,
        Double maxAllowedStalenessMin
) {}
