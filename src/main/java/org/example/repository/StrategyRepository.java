package org.example.repository;

import org.example.model.CacheStrategyType;
import org.example.model.Strategy;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface StrategyRepository extends JpaRepository<Strategy, Long> {

    @Query("SELECT s FROM Strategy s ORDER BY s.efficiencyScore DESC")
    List<Strategy> findAllOrderByEfficiencyScoreDesc();

    boolean existsByType(CacheStrategyType type);

    boolean existsByName(String name);
}
