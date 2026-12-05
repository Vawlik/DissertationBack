package org.example.repository;

import org.example.model.CacheResults;
import org.example.model.LoadPattern;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Optional;

/**
 * Хранилище результатов имитационных прогонов: поиск по сигнатуре условий
 * для переиспользования симуляции и очистка перед удалением стратегии.
 */
@Repository
public interface CacheResultsRepository extends JpaRepository<CacheResults, Long> {
    /** Поиск результата прогона по сигнатуре условий — переиспользование симуляции (§2.3). */
    Optional<CacheResults> findFirstByStrategyIdAndLoadPatternAndSimSignatureOrderByIdDesc(
            Long strategyId, LoadPattern loadPattern, String simSignature);

    /** Очистка результатов перед удалением стратегии (FK strategy_id). */
    void deleteByStrategyId(Long strategyId);
}
