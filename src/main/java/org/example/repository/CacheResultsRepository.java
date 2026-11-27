package org.example.repository;

import org.example.model.CacheResults;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface CacheResultsRepository extends JpaRepository<CacheResults, Long> {
    List<CacheResults> findByStrategyId(Long strategyId);
    List<CacheResults> findByLoadPattern(String loadPattern);
}