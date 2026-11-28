package org.example.controller;

import lombok.RequiredArgsConstructor;
import org.example.model.Strategy;
import org.example.repository.CacheResultsRepository;
import org.example.repository.StrategyRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Справочник архитектур кэширования. Просмотр открыт гостям,
 * изменение справочника (добавление/удаление) — только администратору.
 */
@RestController
@RequestMapping("/api/strategies")
@RequiredArgsConstructor
public class StrategyController {

    private final StrategyRepository strategyRepository;
    private final CacheResultsRepository cacheResultsRepository;

    @GetMapping
    public ResponseEntity<List<Strategy>> getAllStrategies() {
        return ResponseEntity.ok(strategyRepository.findAllOrderByEfficiencyScoreDesc());
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Strategy> createStrategy(@RequestBody Strategy strategy) {
        return ResponseEntity.ok(strategyRepository.save(strategy));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Strategy> getStrategyById(@PathVariable Long id) {
        return strategyRepository.findById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public ResponseEntity<Void> deleteStrategy(@PathVariable Long id) {
        if (!strategyRepository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        // Результаты симуляций удаляются раньше стратегии (FK strategy_id)
        cacheResultsRepository.deleteByStrategyId(id);
        strategyRepository.deleteById(id);
        return ResponseEntity.ok().build();
    }
}
