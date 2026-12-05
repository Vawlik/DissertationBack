package org.example.auth;

/**
 * Refresh-токен недействителен (неизвестен, истёк, отозван или переиспользован):
 * клиенту отвечает 401, повторные попытки обновления бессмысленны — нужен вход.
 */
public class InvalidRefreshTokenException extends RuntimeException {

    public InvalidRefreshTokenException(String message) {
        super(message);
    }
}
