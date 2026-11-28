package org.example.controller;

import lombok.RequiredArgsConstructor;
import org.example.method.EvaluationMethodService;
import org.example.method.EvaluationReport;
import org.example.model.EvaluationRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * API многокритериальной оценки и выбора архитектуры кэширования (СППР).
 */
@RestController
@RequestMapping("/api/evaluation")
@RequiredArgsConstructor
public class EvaluationController {

    private final EvaluationMethodService evaluationMethodService;

    /** Многокритериальная оценка выбранных стратегий на заданном профиле нагрузки. */
    @PostMapping("/calculate")
    public ResponseEntity<?> calculateBestStrategy(@RequestBody EvaluationRequest request) {
        try {
            EvaluationReport report = evaluationMethodService.evaluate(request);
            return ResponseEntity.ok(report);
        } catch (IllegalArgumentException e) {
            // Нарушение предусловий: несогласованная матрица AHP, пустой выбор и т.п.
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Профиль устойчивости: прогон метода по полной матрице сценариев нагрузки
     * (чтение-доминирующий, интенсивное обновление, Ципф) одним запросом.
     */
    @PostMapping("/matrix")
    public ResponseEntity<?> evaluationMatrix(@RequestBody EvaluationRequest request) {
        try {
            return ResponseEntity.ok(evaluationMethodService.evaluateMatrix(request));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}
