package org.example.controller;

import org.example.model.CacheStrategyType;
import org.example.model.Strategy;
import org.example.repository.StrategyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.security.rate-limit.enabled=false")
@AutoConfigureMockMvc
@Transactional
class StrategyControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StrategyRepository strategyRepository;

    private Strategy testStrategy;

    @BeforeEach
    void setUp() {
        // Создаем тестовую стратегию (не удаляя существующие!)
        testStrategy = Strategy.builder()
                .name("Test Strategy For Testing")
                .type(CacheStrategyType.IN_MEMORY)
                .description("Test description for automated tests")
                .efficiencyScore(0.9999)
                .build();

        strategyRepository.save(testStrategy);
    }

    @Test
    void testGetAllStrategies() throws Exception {
        mockMvc.perform(get("/api/strategies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
    }

    @Test
    void testGetStrategyById() throws Exception {
        mockMvc.perform(get("/api/strategies/" + testStrategy.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Test Strategy For Testing"))
                .andExpect(jsonPath("$.efficiencyScore").value(0.9999));
    }

    @Test
    void testGetNonExistentStrategy() throws Exception {
        mockMvc.perform(get("/api/strategies/99999"))
                .andExpect(status().isNotFound());
    }
}