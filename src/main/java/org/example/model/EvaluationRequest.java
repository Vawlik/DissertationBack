package org.example.model;

import java.util.List;
import java.util.Map;

public record EvaluationRequest(
        List<Long> strategyIds,
        LoadPattern loadPattern, // <-- БЫЛО String, СТАЛО enum
        Map<String, Double> weights,
        Double maxAllowedStalenessMin
) {}