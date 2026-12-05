package org.example.controller;

import org.example.CacheEvaluationApplication;
import org.example.auth.JwtProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Профиль prod — развёртывание вне локальной разработки: cookie refresh-токена
 * отправляется только по HTTPS, а секрет подписи JWT не подменяется демонстрационным.
 */
@SpringBootTest(properties = {"spring.profiles.active=prod", "app.security.jwt.secret=" + ProdProfileTest.TEST_SECRET,
        "app.security.rate-limit.enabled=false"})
@AutoConfigureMockMvc
@Transactional
class ProdProfileTest {

    /** Произвольный ключ достаточной длины: проверяется поведение профиля, а не значение секрета. */
    static final String TEST_SECRET = "test-only-secret-for-prod-profile-checks-0123456789abcdef";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtProperties jwtProperties;

    @Autowired
    private Environment environment;

    @Test
    void refreshCookieIsMarkedSecureInProd() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"admin\"}"))
                .andExpect(status().isOk())
                .andReturn();

        String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(setCookie).contains("Secure").contains("HttpOnly").contains("SameSite=Strict");
        assertTrue(jwtProperties.isCookieSecure());
    }

    @Test
    void clientAddressBehindReverseProxyIsResolvedFromForwardedHeaders() {
        assertThat(environment.getProperty("server.forward-headers-strategy")).isEqualTo("native");
    }

    @Test
    void prodProfileDoesNotStartWithoutSecret() {
        // Секрет задан пустым явно: перекрывает и переменную окружения, и локальный config/application.properties.
        // Ведение журнала отключено, чтобы ожидаемый отказ старта не выглядел ошибкой в выводе тестов
        Throwable failure = catchThrowable(() -> new SpringApplicationBuilder(CacheEvaluationApplication.class)
                .profiles("prod")
                .run("--spring.main.web-application-type=none", "--app.security.jwt.secret=",
                        "--logging.level.root=OFF"));

        assertThat(failure).hasRootCauseInstanceOf(IllegalStateException.class);
        assertThat(failure).rootCause().hasMessageContaining("JWT_SECRET");
    }
}
