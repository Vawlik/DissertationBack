package org.example.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Ответы REST API об отказе в доступе в едином JSON-формате вместо пустого тела
 * Spring Security (понятно и в интерфейсе, и при ручной проверке API):
 * <ul>
 *   <li>401 — запрос без действительных учётных данных (нет токена, токен испорчен
 *       или истёк, сессия отозвана); для запросов с токеном добавляется стандартный
 *       challenge {@code WWW-Authenticate} с кодом ошибки (RFC 6750);</li>
 *   <li>403 — учётные данные действительны, но роли недостаточно;</li>
 *   <li>429 — превышен лимит частоты запросов ({@link RateLimitFilter}); заголовок
 *       {@code Retry-After} указывает, через сколько секунд повторить.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class RestAccessRejections implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final ObjectMapper objectMapper;

    /** Тело ответа об отказе. */
    public record Rejection(boolean success, String message) {
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        // Описание ошибки декодера не раскрывается: оно содержит внутренние детали проверки токена
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        if (authException instanceof OAuth2AuthenticationException oauth2Error) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE,
                    "Bearer error=\"" + oauth2Error.getError().getErrorCode() + "\"");
            write(response, new Rejection(false, "Недействительный или истёкший токен доступа"));
            return;
        }
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        write(response, new Rejection(false, "Требуется вход в систему"));
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        write(response, new Rejection(false, "Недостаточно прав для выполнения операции"));
    }

    /** Лимит частоты запросов исчерпан: {@code retryAfterSeconds} — до восстановления одного запроса. */
    public void rejectTooManyRequests(HttpServletResponse response, long retryAfterSeconds) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds));
        write(response, new Rejection(false, "Слишком много запросов. Повторите через " + retryAfterSeconds + " с"));
    }

    private void write(HttpServletResponse response, Rejection rejection) throws IOException {
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getWriter(), rejection);
    }
}
