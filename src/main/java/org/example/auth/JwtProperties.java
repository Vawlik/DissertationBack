package org.example.auth;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

/**
 * Параметры JWT-аутентификации (префикс {@code app.security.jwt}).
 * <ul>
 *   <li>{@code secret} — секрет подписи access-токенов (HMAC-SHA256), не менее 32 байт;
 *       в эксплуатации задаётся переменной окружения {@code JWT_SECRET}, при локальной
 *       разработке — файлом {@code config/application.properties} (создаёт new-jwt-secret.ps1);</li>
 *   <li>{@code accessTokenMinutes} — время жизни access-токена;</li>
 *   <li>{@code sessionDays} — абсолютный срок сессии (семейства refresh-токенов) с момента входа;</li>
 *   <li>{@code cookieSecure} — флаг {@code Secure} cookie refresh-токена (профиль prod включает его
 *       для работы по HTTPS);</li>
 *   <li>{@code refreshGraceSeconds} — льготное окно повторного предъявления предыдущего
 *       refresh-токена при параллельном обновлении (две вкладки), не считающееся кражей.</li>
 * </ul>
 * Некорректная конфигурация обнаруживается при старте, а не первым запросом на вход.
 */
@Slf4j
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.security.jwt")
public class JwtProperties {

    /** Имя httpOnly-cookie с refresh-токеном. */
    public static final String REFRESH_COOKIE = "cache_eval_refresh";

    /** Маркер демонстрационного секрета: для него при старте выводится предупреждение. */
    private static final String DEV_SECRET_PREFIX = "dev-only-";

    /** Минимальная длина ключа HMAC-SHA256 (256 бит — размер выхода хеш-функции, RFC 7518 §3.2). */
    private static final int MIN_SECRET_BYTES = 32;

    /** Секрет подписи access-токенов. */
    private String secret;

    /** Время жизни access-токена, минут. */
    private long accessTokenMinutes = 15;

    /** Абсолютный срок сессии с момента входа, дней. */
    private long sessionDays = 7;

    /** Издатель (claim {@code iss}) — приёмник принимает только свои токены. */
    private String issuer = "cache-eval-dss";

    /** Флаг {@code Secure} cookie refresh-токена: включается при работе по HTTPS. */
    private boolean cookieSecure = false;

    /** Льготное окно повторного предъявления предыдущего refresh-токена, секунд. */
    private long refreshGraceSeconds = 20;

    @PostConstruct
    void validate() {
        int secretBytes = secret == null ? 0 : secret.getBytes(StandardCharsets.UTF_8).length;
        if (secretBytes < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "app.security.jwt.secret должен содержать не менее " + MIN_SECRET_BYTES
                            + " байт (HMAC-SHA256); задайте переменную окружения JWT_SECRET"
                            + " или выполните new-jwt-secret.ps1 для локальной разработки");
        }
        if (accessTokenMinutes <= 0 || sessionDays <= 0 || refreshGraceSeconds < 0) {
            throw new IllegalStateException(
                    "Сроки действия токенов (app.security.jwt.*) должны быть положительными");
        }
        if (sessionDays * 24 * 60 <= accessTokenMinutes) {
            throw new IllegalStateException("Срок сессии должен превышать время жизни access-токена");
        }
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalStateException("app.security.jwt.issuer не должен быть пустым");
        }
        if (secret.startsWith(DEV_SECRET_PREFIX)) {
            log.warn("Используется демонстрационный секрет JWT: только для локальной разработки. "
                    + "Выполните new-jwt-secret.ps1 или задайте переменную окружения JWT_SECRET");
        }
    }

    /** Ключ подписи и проверки access-токенов. */
    public SecretKey hmacKey() {
        return new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }
}
