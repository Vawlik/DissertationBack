package org.example.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Ограничение частоты запросов на уровне фильтра, без веб-сервера: путь и адрес
 * клиента задаются такими, как их передаёт сервлет-контейнер.
 */
class RateLimitFilterTest {

    private static final String LOGIN = "/api/auth/login";
    private static final String CALCULATE = "/api/evaluation/calculate";
    private static final String STRATEGIES = "/api/strategies";

    private static final int TOO_MANY_REQUESTS = HttpStatus.TOO_MANY_REQUESTS.value();

    private RateLimitFilter filter;

    /** Конечная точка цепочки: отмечает прохождение запроса ответом 204. */
    private static final class Endpoint extends HttpServlet {
        private static final long serialVersionUID = 1L;

        @Override
        protected void service(HttpServletRequest request, HttpServletResponse response) {
            response.setStatus(HttpServletResponse.SC_NO_CONTENT);
        }
    }

    @BeforeEach
    void setUp() {
        filter = newFilter(limits(3, 2, 4));
    }

    private static RateLimitFilter newFilter(RateLimitProperties properties) {
        return new RateLimitFilter(properties, new RestAccessRejections(new ObjectMapper()));
    }

    private static RateLimitProperties limits(long auth, long evaluation, long api) {
        RateLimitProperties properties = new RateLimitProperties();
        properties.setAuthRequestsPerMinute(auth);
        properties.setEvaluationRequestsPerMinute(evaluation);
        properties.setApiRequestsPerMinute(api);
        return properties;
    }

    @Test
    void requestsWithinLimitPassAndTheNextOneIsRejectedWithRetryAfter() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertEquals(HttpServletResponse.SC_NO_CONTENT, handle("POST", LOGIN, "10.0.0.1").getStatus());
        }

        MockHttpServletResponse rejected = handle("POST", LOGIN, "10.0.0.1");
        assertEquals(TOO_MANY_REQUESTS, rejected.getStatus());
        long retryAfterSeconds = Long.parseLong(rejected.getHeader("Retry-After"));
        assertTrue(retryAfterSeconds >= 1 && retryAfterSeconds <= 60,
                "ожидание восстановления одного запроса — от 1 секунды до окна лимита");
        assertTrue(rejected.getContentAsString().contains("Слишком много запросов"));
    }

    @Test
    void limitIsCountedPerClientAddress() throws Exception {
        exhaustLoginLimit("10.0.0.1");

        assertEquals(HttpServletResponse.SC_NO_CONTENT, handle("POST", LOGIN, "10.0.0.2").getStatus(),
                "другой адрес клиента располагает собственным лимитом");
    }

    @Test
    void eachGroupOfAddressesHasItsOwnLimit() throws Exception {
        for (int i = 0; i < 2; i++) {
            assertEquals(HttpServletResponse.SC_NO_CONTENT, handle("POST", CALCULATE, "10.0.0.1").getStatus());
        }
        assertEquals(TOO_MANY_REQUESTS, handle("POST", CALCULATE, "10.0.0.1").getStatus());

        assertEquals(HttpServletResponse.SC_NO_CONTENT, handle("GET", STRATEGIES, "10.0.0.1").getStatus(),
                "исчерпанный лимит моделирования не расходует лимит остальных адресов API");
        assertEquals(HttpServletResponse.SC_NO_CONTENT, handle("POST", LOGIN, "10.0.0.1").getStatus(),
                "и не расходует лимит входа");
    }

    @Test
    void addressesOutsideApiAndPreflightRequestsAreNotLimited() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertEquals(HttpServletResponse.SC_NO_CONTENT,
                    handle("GET", "/swagger-ui/index.html", "10.0.0.1").getStatus());
            assertEquals(HttpServletResponse.SC_NO_CONTENT, handle("OPTIONS", LOGIN, "10.0.0.1").getStatus());
        }
    }

    @Test
    void disabledLimitPassesEveryRequest() throws Exception {
        RateLimitProperties properties = limits(1, 1, 1);
        properties.setEnabled(false);
        RateLimitFilter disabled = newFilter(properties);

        for (int i = 0; i < 10; i++) {
            assertEquals(HttpServletResponse.SC_NO_CONTENT, handle(disabled, "POST", LOGIN, "10.0.0.1").getStatus());
        }
    }

    @Test
    void trackingManyClientsKeepsExhaustedLimits() throws Exception {
        exhaustLoginLimit("10.0.0.1");

        // Порог вытеснения корзин — 10 000 клиентов: обращение нового клиента запускает очистку,
        // но исчерпанная корзина ещё не наполнилась и обязана сохраниться
        for (int i = 0; i <= 10_000; i++) {
            String address = "192.168." + (i / 256) + "." + (i % 256);
            assertEquals(HttpServletResponse.SC_NO_CONTENT, handle("GET", STRATEGIES, address).getStatus());
        }

        assertEquals(TOO_MANY_REQUESTS, handle("POST", LOGIN, "10.0.0.1").getStatus());
    }

    private void exhaustLoginLimit(String clientAddress) throws Exception {
        for (int i = 0; i < 3; i++) {
            assertEquals(HttpServletResponse.SC_NO_CONTENT, handle("POST", LOGIN, clientAddress).getStatus());
        }
        assertEquals(TOO_MANY_REQUESTS, handle("POST", LOGIN, clientAddress).getStatus());
    }

    private MockHttpServletResponse handle(String method, String path, String clientAddress) throws Exception {
        return handle(filter, method, path, clientAddress);
    }

    private static MockHttpServletResponse handle(RateLimitFilter target, String method, String path,
                                                 String clientAddress) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);
        request.setRemoteAddr(clientAddress);
        MockHttpServletResponse response = new MockHttpServletResponse();
        target.doFilter(request, response, new MockFilterChain(new Endpoint()));
        return response;
    }
}
