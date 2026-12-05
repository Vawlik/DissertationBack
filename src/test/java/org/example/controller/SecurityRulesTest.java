package org.example.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Проверка ролевой модели доступа: гость / пользователь / администратор.
 * Класс открыт транзакцией: сессии входа и тестовые записи не остаются в базе.
 */
@SpringBootTest(properties = "app.security.rate-limit.enabled=false")
@AutoConfigureMockMvc
@Transactional
class SecurityRulesTest {

    /** Тип JSON-ответа: объект с полями-значениями (идентификаторы приходят числами). */
    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {
    };

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;

    private String login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", username, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        String token = (String) json(result).get("token");
        assertNotNull(token, "логин должен выдавать токен");
        return token;
    }

    /** Тело ответа как типизированный JSON-объект (без сырого типа Map). */
    private Map<String, Object> json(MvcResult result) throws Exception {
        return objectMapper.readValue(result.getResponse().getContentAsString(), JSON_OBJECT);
    }

    // ---- Гость (без токена) ----

    @Test
    void guestSeesStrategiesAndRunsEvaluation() throws Exception {
        mockMvc.perform(get("/api/strategies"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/evaluation/calculate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "strategyIds", List.of(1, 4),
                                "loadPattern", "READ_HEAVY",
                                "simParams", Map.of("requestCount", 5000),
                                "maxAllowedStalenessMin", 5))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recommendedStrategy").isNotEmpty());
    }

    @Test
    void guestCannotAccessReportsOrManageStrategies() throws Exception {
        // Без действительных учётных данных — 401 (а не 403: роль здесь ни при чём)
        mockMvc.perform(get("/api/reports"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
        mockMvc.perform(post("/api/reports/generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/strategies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/strategies/1")).andExpect(status().isUnauthorized());
    }

    // ---- Пользователь ----

    @Test
    void userCreatesAndSeesOwnReports() throws Exception {
        String token = login("user", "user");

        MvcResult created = mockMvc.perform(post("/api/reports/generate")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Тест-отчёт пользователя",
                                "summary", "Проверка ролевой модели",
                                "scores", Map.of("In-Memory Cache", 0.9),
                                "recommendedStrategy", "In-Memory Cache"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ownerUsername").value("user"))
                .andReturn();
        Map<String, Object> report = json(created);

        mockMvc.perform(get("/api/reports").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].ownerUsername").value("user"));

        // Свой отчёт пользователь удалить может
        mockMvc.perform(delete("/api/reports/" + report.get("id"))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void userCannotManageStrategies() throws Exception {
        String token = login("user", "user");
        mockMvc.perform(post("/api/strategies")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/strategies/1")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    // ---- Администратор ----

    @Test
    void adminAddsAndDeletesStrategy() throws Exception {
        String token = login("admin", "admin");

        MvcResult created = mockMvc.perform(post("/api/strategies")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "TEST-ADMIN-STRATEGY",
                                "type", "MEMCACHED",
                                "description", "Создана в тесте безопасности"))))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> strategy = json(created);

        mockMvc.perform(delete("/api/strategies/" + strategy.get("id"))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void adminSeesAndDeletesReportsOfOtherUsers() throws Exception {
        // Пользователь создаёт отчёт
        String userToken = login("user", "user");
        MvcResult created = mockMvc.perform(post("/api/reports/generate")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Отчёт для проверки админа",
                                "summary", "s", "scores", Map.of("X", 1.0),
                                "recommendedStrategy", "X"))))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> report = json(created);

        // Администратор видит его в полном списке и удаляет
        String adminToken = login("admin", "admin");
        mockMvc.perform(get("/api/reports").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.ownerUsername == 'user')]").exists());

        mockMvc.perform(delete("/api/reports/" + report.get("id"))
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
    }

    @Test
    void invalidTokenIsRejected() throws Exception {
        // Токен предъявлен, но испорчен: 401 с кодом ошибки в challenge (RFC 6750)
        mockMvc.perform(get("/api/reports").header("Authorization", "Bearer unknown-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", containsString("invalid_token")));
    }

    // ---- Расценки TCO в запросе оценки ----

    @Test
    void guestCanOverrideTcoPricesAndReceivesEffectiveOnes() throws Exception {
        mockMvc.perform(post("/api/evaluation/calculate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "strategyIds", List.of(1, 4),
                                "loadPattern", "READ_HEAVY",
                                "simParams", Map.of("requestCount", 5000),
                                "tcoPrices", Map.of("cpuPricePerMillionOps", 12.5),
                                "maxAllowedStalenessMin", 5))))
                .andExpect(status().isOk())
                // Устойчивость оценена по полному плану сценариев нагрузки
                .andExpect(jsonPath("$.stabilityInfo.scenarioCount").value(27))
                .andExpect(jsonPath("$.stabilityInfo.iterations").value(500))
                // В ответе — фактически применённые расценки: заданная и значения по умолчанию
                .andExpect(jsonPath("$.scenario.tcoPrices.cpuPricePerMillionOps").value(12.5))
                .andExpect(jsonPath("$.scenario.tcoPrices.opsCostPerNodeMonth").value(20.0));
    }

    @Test
    void negativeTcoPricesAreRejected() throws Exception {
        mockMvc.perform(post("/api/evaluation/calculate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "strategyIds", List.of(1, 4),
                                "loadPattern", "READ_HEAVY",
                                "tcoPrices", Map.of("memoryPricePerGbMonth", -1),
                                "maxAllowedStalenessMin", 5))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Расценки TCO должны быть конечными неотрицательными числами"));
    }
}
