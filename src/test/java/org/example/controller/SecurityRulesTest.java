package org.example.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Проверка ролевой модели доступа: гость / пользователь / администратор.
 */
@SpringBootTest
@AutoConfigureMockMvc
class SecurityRulesTest {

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
        Map<?, ?> body = objectMapper.readValue(result.getResponse().getContentAsString(), Map.class);
        String token = (String) body.get("token");
        assertNotNull(token, "логин должен выдавать токен");
        return token;
    }

    // ---- Гость (без токена) ----

    @Test
    void гость_видитСтратегии_иЗапускаетОценку() throws Exception {
        mockMvc.perform(get("/api/strategies"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/evaluation/calculate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "strategyIds", java.util.List.of(1, 4),
                                "loadPattern", "READ_HEAVY",
                                "simParams", Map.of("requestCount", 5000),
                                "maxAllowedStalenessMin", 5))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recommendedStrategy").isNotEmpty());
    }

    @Test
    void гость_неИмеетДоступаКОтчетам_иУправлениюСтратегиями() throws Exception {
        mockMvc.perform(get("/api/reports")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/reports/generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/strategies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/strategies/1")).andExpect(status().isForbidden());
    }

    // ---- Пользователь ----

    @Test
    void пользователь_создаетИВидитСвоиОтчеты() throws Exception {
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
        Map<?, ?> report = objectMapper.readValue(created.getResponse().getContentAsString(), Map.class);

        mockMvc.perform(get("/api/reports").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].ownerUsername").value("user"));

        // Свой отчёт пользователь удалить может
        mockMvc.perform(delete("/api/reports/" + report.get("id"))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void пользователь_неможетУправлятьСтратегиями() throws Exception {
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
    void админ_добавляетИУдаляетСтратегию() throws Exception {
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
        Map<?, ?> strategy = objectMapper.readValue(created.getResponse().getContentAsString(), Map.class);

        mockMvc.perform(delete("/api/strategies/" + strategy.get("id"))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void админ_видитОтчётыДругихПользователей_иМожетИхУдалить() throws Exception {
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
        Map<?, ?> report = objectMapper.readValue(created.getResponse().getContentAsString(), Map.class);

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
    void недействительныйТокен_отклоняется() throws Exception {
        mockMvc.perform(get("/api/reports").header("Authorization", "Bearer unknown-token"))
                .andExpect(status().isForbidden());
    }
}
