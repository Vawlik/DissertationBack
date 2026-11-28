package org.example.auth;

import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Хранилище токенов сессий (прототип СППР).
 *
 * Токен выдаётся при входе и живёт до перезапуска сервера — осознанное
 * допущение прототипа: персистентные сессии и refresh-токены не требуются
 * для демонстрации ролевой модели. Для продакшена заменяется на JWT/сессии.
 */
@Service
public class TokenService {

    /** Аутентифицированный пользователь (principal фильтра безопасности). */
    public record AuthUser(String username, String role) {
    }

    private final Map<String, AuthUser> tokens = new ConcurrentHashMap<>();

    /** Выдача токена после успешной проверки учётных данных. */
    public String issue(String username, String role) {
        String token = UUID.randomUUID().toString();
        tokens.put(token, new AuthUser(username, role));
        return token;
    }

    /** Валидация токена → пользователь или пусто (неизвестный/отозванный токен). */
    public Optional<AuthUser> validate(String token) {
        return Optional.ofNullable(token).map(tokens::get);
    }

    /** Отзыв токена при выходе из системы. */
    public void revoke(String token) {
        if (token != null) {
            tokens.remove(token);
        }
    }
}
