package org.example.service;

import lombok.RequiredArgsConstructor;
import org.example.model.*;
import org.example.repository.CacheResultsRepository;
import org.example.repository.ReportRepository;
import org.example.repository.StrategyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class EvaluationService {

    private final StrategyRepository strategyRepository;
    private final CacheResultsRepository cacheResultsRepository;
    private final ReportRepository reportRepository;

    @Transactional
    public Map<String, Object> evaluateStrategies(EvaluationRequest request) {
        List<Strategy> strategies = strategyRepository.findAllById(request.strategyIds());
        Map<String, Map<String, Double>> detailedScores = new LinkedHashMap<>();
        Map<String, Double> finalScores = new LinkedHashMap<>();

        double wLatency = request.weights().getOrDefault("latency", 0.4);
        double wHitRate = request.weights().getOrDefault("hitRate", 0.4);
        double wTco = request.weights().getOrDefault("tco", 0.2);
        double maxStaleness = request.maxAllowedStalenessMin() != null ? request.maxAllowedStalenessMin() : 5.0;

        for (Strategy strategy : strategies) {
            // 1. Получаем или генерируем метрики
            CacheResults metrics = getOrSimulateMetrics(strategy, request.loadPattern());

            // 2. Нормализация показателей
            double normalizedLatency = Math.max(0.0, 1.0 - (metrics.getAvgLatency() / 200.0));
            double hitRate = metrics.getHitRate() != null ? metrics.getHitRate() : 0.0;

            // 3. Расчёт TCO
            double tcoCost = (metrics.getMemoryUsagePercent() * 0.1) + (metrics.getMissRate() * 100 * 0.01);
            double normalizedTco = Math.max(0.0, 1.0 - (tcoCost / 50.0));

            // 4. Штрафная функция за согласованность
            double consistencyPenalty = calculateConsistencyPenalty(strategy, maxStaleness);

            // 5. Итоговая многокритериальная оценка
            double rawScore = (normalizedLatency * wLatency) +
                    (hitRate * wHitRate) +
                    (normalizedTco * wTco);

            double finalScore = rawScore * consistencyPenalty;

            strategy.setEfficiencyScore(finalScore);
            strategyRepository.save(strategy);

            Map<String, Double> details = new HashMap<>();
            details.put("latencyScore", normalizedLatency);
            details.put("hitRateScore", hitRate);
            details.put("tcoScore", normalizedTco);
            details.put("consistencyPenalty", consistencyPenalty);
            details.put("finalScore", finalScore);

            detailedScores.put(strategy.getName(), details);
            finalScores.put(strategy.getName(), finalScore);
        }

        String recommended = finalScores.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse("Недостаточно данных");

        Map<String, Object> result = new HashMap<>();
        result.put("recommendedStrategy", recommended);
        result.put("finalScores", finalScores);
        result.put("detailedScores", detailedScores);

        return result;
    }

    /**
     * Штрафная функция из пункта 1.4: S(x) = e^(alpha * (x - threshold))
     */
    private double calculateConsistencyPenalty(Strategy strategy, double maxAllowedStaleness) {
        double actualStaleness = switch (strategy.getType()) {
            case IN_MEMORY -> 1.0;
            case REDIS_STANDALONE -> 1.5;
            case REDIS_CLUSTER -> 2.0;
            case MEMCACHED -> 2.5;
            case CDN_EDGE -> 10.0;
        };

        if (actualStaleness <= maxAllowedStaleness) {
            return 1.0;
        } else {
            double alpha = 0.5;
            double penalty = Math.exp(-alpha * (actualStaleness - maxAllowedStaleness));
            return Math.max(0.1, penalty);
        }
    }

    private CacheResults getOrSimulateMetrics(Strategy strategy, LoadPattern loadPattern) {
        CacheResults mockResults = new CacheResults();
        mockResults.setStrategy(strategy);
        mockResults.setLoadPattern(loadPattern);

        switch (strategy.getType()) {
            case IN_MEMORY -> {
                mockResults.setAvgLatency(2.0);
                mockResults.setHitRate(loadPattern == LoadPattern.READ_HEAVY ? 0.95 : 0.60);
                mockResults.setMissRate(1.0 - mockResults.getHitRate());
                mockResults.setMemoryUsagePercent(45.0);
            }
            case REDIS_STANDALONE -> {
                mockResults.setAvgLatency(3.0);
                mockResults.setHitRate(loadPattern == LoadPattern.WRITE_HEAVY ? 0.80 : 0.92);
                mockResults.setMissRate(1.0 - mockResults.getHitRate());
                mockResults.setMemoryUsagePercent(35.0);
            }
            case REDIS_CLUSTER -> {
                mockResults.setAvgLatency(5.0);
                mockResults.setHitRate(loadPattern == LoadPattern.WRITE_HEAVY ? 0.75 : 0.90);
                mockResults.setMissRate(1.0 - mockResults.getHitRate());
                mockResults.setMemoryUsagePercent(30.0);
            }
            case MEMCACHED -> {
                mockResults.setAvgLatency(4.0);
                mockResults.setHitRate(loadPattern == LoadPattern.WRITE_HEAVY ? 0.70 : 0.88);
                mockResults.setMissRate(1.0 - mockResults.getHitRate());
                mockResults.setMemoryUsagePercent(25.0);
            }
            case CDN_EDGE -> {
                mockResults.setAvgLatency(loadPattern == LoadPattern.ZIPF_DISTRIBUTION ? 15.0 : 50.0);
                mockResults.setHitRate(loadPattern == LoadPattern.ZIPF_DISTRIBUTION ? 0.85 : 0.40);
                mockResults.setMissRate(1.0 - mockResults.getHitRate());
                mockResults.setMemoryUsagePercent(5.0);
            }
        }
        return mockResults;
    }

    @Transactional
    public CacheResults saveTestResult(CacheResults result) {
        return cacheResultsRepository.save(result);
    }

    @Transactional
    public Report generateReport(String title, Map<String, Object> evaluationResult) {
        try {
            String comparisonJsonString = new com.fasterxml.jackson.databind.ObjectMapper()
                    .writeValueAsString(evaluationResult.get("finalScores"));

            Report report = Report.builder()
                    .title(title)
                    .summary("Отчёт сгенерирован: " + LocalDateTime.now())
                    .recommendedStrategy((String) evaluationResult.get("recommendedStrategy"))
                    .comparisonTable(comparisonJsonString)
                    .generatedAt(LocalDateTime.now())
                    .build();

            return reportRepository.save(report);
        } catch (Exception e) {
            throw new RuntimeException("Ошибка при генерации отчёта: " + e.getMessage(), e);
        }
    }
}