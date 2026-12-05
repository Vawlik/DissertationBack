package org.example.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Ограничение частоты запросов по настоящему HTTP: запросы теста приходят с 127.0.0.1,
 * то есть с адреса, который Tomcat считает доверенным внутренним прокси, — поэтому
 * адрес клиента задаётся заголовком X-Forwarded-For, как за обратным прокси.
 * Лимит группы входа проверяется на выходе из системы: адрес относится к той же группе
 * {@code /api/auth/} и отвечает 200 без учётных данных.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.security.rate-limit.auth-requests-per-minute=3",
        "app.security.rate-limit.evaluation-requests-per-minute=2",
        "app.security.rate-limit.api-requests-per-minute=4"})
class RateLimitTest {

    private static final String LOGOUT = "/api/auth/logout";

    /** Статусы ответов проверяются тестами, поэтому ошибки 4xx не превращаются в исключения. */
    private final RestTemplate rest = statusPreservingRestTemplate();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    private static RestTemplate statusPreservingRestTemplate() {
        RestTemplate restTemplate = new RestTemplate();
        restTemplate.setErrorHandler(new ResponseErrorHandler() {
            @Override
            public boolean hasError(ClientHttpResponse response) {
                return false;
            }

            @Override
            public void handleError(ClientHttpResponse response) {
                // ответ возвращается вызывающему коду как есть
            }
        });
        return restTemplate;
    }

    @Test
    void authRequestsAreLimitedPerClientAddress() {
        String client = "203.0.113.10";
        for (int i = 0; i < 3; i++) {
            assertEquals(HttpStatus.OK, post(client, LOGOUT, null).getStatusCode(),
                    "в пределах лимита запрос проходит к обработчику");
        }

        ResponseEntity<byte[]> rejected = post(client, LOGOUT, null);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, rejected.getStatusCode());
        long retryAfterSeconds = Long.parseLong(rejected.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
        assertTrue(retryAfterSeconds >= 1 && retryAfterSeconds <= 60);
        assertTrue(body(rejected).contains("Слишком много запросов"), body(rejected));

        assertEquals(HttpStatus.OK, post("203.0.113.11", LOGOUT, null).getStatusCode(),
                "другой адрес клиента располагает собственным лимитом");
    }

    @Test
    void encodedPathFallsUnderTheSameLimit() {
        String client = "203.0.113.20";
        for (int i = 0; i < 3; i++) {
            post(client, LOGOUT, null);
        }

        // Контейнер декодирует путь до сопоставления с обработчиком: /api/auth/%6Cogout — тот же адрес
        URI encodedLogout = URI.create(url("/api/auth/%6Cogout"));
        ResponseEntity<byte[]> rejected = rest.exchange(encodedLogout, HttpMethod.POST,
                request(client, null, null), byte[].class);

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, rejected.getStatusCode());
    }

    @Test
    void evaluationHasItsOwnLimitAndLeavesOtherApiAvailable() throws Exception {
        String client = "203.0.113.30";
        List<Long> strategyIds = firstTwoStrategyIds(client);
        String evaluationBody = "{\"strategyIds\":[" + strategyIds.get(0) + "," + strategyIds.get(1) + "],"
                + "\"loadPattern\":\"READ_HEAVY\",\"simParams\":null,\"ahpMatrix\":null,"
                + "\"tcoPrices\":null,\"maxAllowedStalenessMin\":null}";
        for (int i = 0; i < 2; i++) {
            assertEquals(HttpStatus.OK, post(client, "/api/evaluation/calculate", evaluationBody).getStatusCode());
        }

        assertEquals(HttpStatus.TOO_MANY_REQUESTS,
                post(client, "/api/evaluation/calculate", evaluationBody).getStatusCode());
        assertEquals(HttpStatus.OK, get(client, "/api/strategies").getStatusCode(),
                "исчерпанный лимит моделирования не расходует лимит остальных адресов API");
    }

    @Test
    void remainingApiAddressesAreLimitedToo() {
        String client = "203.0.113.40";
        for (int i = 0; i < 4; i++) {
            assertEquals(HttpStatus.OK, get(client, "/api/strategies").getStatusCode());
        }

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, get(client, "/api/strategies").getStatusCode());
    }

    @Test
    void addressOfDirectCallerIsUsedWhenThereIsNoProxyHeader() {
        for (int i = 0; i < 3; i++) {
            assertEquals(HttpStatus.OK, post(null, LOGOUT, null).getStatusCode());
        }

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, post(null, LOGOUT, null).getStatusCode(),
                "запросы без X-Forwarded-For считаются по адресу самого отправителя");
        assertEquals(HttpStatus.OK, post("203.0.113.50", LOGOUT, null).getStatusCode());
    }

    private ResponseEntity<byte[]> post(String clientAddress, String path, String jsonBody) {
        return rest.exchange(url(path), HttpMethod.POST,
                request(clientAddress, jsonBody, MediaType.APPLICATION_JSON), byte[].class);
    }

    private ResponseEntity<byte[]> get(String clientAddress, String path) {
        return rest.exchange(url(path), HttpMethod.GET, request(clientAddress, null, null), byte[].class);
    }

    /** Запрос от имени адреса клиента за прокси ({@code null} — без заголовка переадресации). */
    private static HttpEntity<String> request(String clientAddress, String jsonBody, MediaType contentType) {
        HttpHeaders headers = new HttpHeaders();
        if (clientAddress != null) {
            headers.set("X-Forwarded-For", clientAddress);
        }
        if (contentType != null) {
            headers.setContentType(contentType);
        }
        return new HttpEntity<>(jsonBody, headers);
    }

    private List<Long> firstTwoStrategyIds(String clientAddress) throws Exception {
        JsonNode strategies = objectMapper.readTree(get(clientAddress, "/api/strategies").getBody());
        return List.of(strategies.get(0).get("id").asLong(), strategies.get(1).get("id").asLong());
    }

    private String url(String path) {
        return "http://127.0.0.1:" + port + path;
    }

    private static String body(ResponseEntity<byte[]> response) {
        return new String(response.getBody(), StandardCharsets.UTF_8);
    }
}
