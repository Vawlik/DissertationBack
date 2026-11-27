package org.example.controller;

import lombok.RequiredArgsConstructor;
import org.example.model.EvaluationRequest;
import org.example.service.EvaluationService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/evaluation")
@RequiredArgsConstructor
public class EvaluationController {

    private final EvaluationService evaluationService;

    @PostMapping("/calculate")
    public ResponseEntity<Map<String, Object>> calculateBestStrategy(
            @RequestBody EvaluationRequest request) {

        // Теперь передаём ВЕСЬ объект request целиком, а не его части
        Map<String, Object> result = evaluationService.evaluateStrategies(request);

        return ResponseEntity.ok(result);
    }
}