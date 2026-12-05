package org.example.auth;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Выпуск access-токенов — подписанных JWT (RFC 7519, JWS HMAC-SHA256).
 * Токен самодостаточен для проверки подлинности: подпись, срок и издатель проверяются
 * приёмником без обращения к хранилищу. Кроме стандартных claims ({@code sub}, {@code iss},
 * {@code iat}, {@code exp}, {@code jti}) в токен переносятся:
 * <ul>
 *   <li>{@code role} — роль учётной записи ({@code ROLE_*}), основа полномочий;</li>
 *   <li>{@code type} — назначение токена: access-токен нельзя подменить токеном иного типа;</li>
 *   <li>{@code sid} — идентификатор сессии (семейства refresh-токенов): по нему приёмник
 *       проверяет, что сессия не отозвана, — выход из системы действует сразу.</li>
 * </ul>
 * Пароли и иные учётные данные в токен не включаются.
 */
@Service
@RequiredArgsConstructor
public class JwtTokenService {

    /** Значение claim {@code type} для access-токена. */
    public static final String TOKEN_TYPE_ACCESS = "access";

    /** Имена нестандартных claims. */
    public static final String CLAIM_ROLE = "role";
    public static final String CLAIM_TYPE = "type";
    public static final String CLAIM_SESSION = "sid";

    private final JwtEncoder jwtEncoder;
    private final JwtProperties properties;

    /**
     * Выпущенный access-токен.
     *
     * @param value           значение для заголовка {@code Authorization: Bearer}
     * @param expiresAt       срок действия (claim {@code exp})
     * @param expiresInSeconds время жизни в секундах ({@code exp − iat})
     */
    public record AccessToken(String value, Instant expiresAt, long expiresInSeconds) {
    }

    /**
     * @param username  имя пользователя (claim {@code sub}, principal на стороне приёмника)
     * @param role      роль учётной записи
     * @param sessionId идентификатор сессии (claim {@code sid})
     */
    public AccessToken issue(String username, String role, String sessionId) {
        Instant now = Instant.now();
        Duration lifetime = Duration.ofMinutes(properties.getAccessTokenMinutes());
        Instant expiresAt = now.plus(lifetime);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(username)
                .issuer(properties.getIssuer())
                .issuedAt(now)
                .expiresAt(expiresAt)
                .id(UUID.randomUUID().toString())
                .claim(CLAIM_ROLE, role)
                .claim(CLAIM_TYPE, TOKEN_TYPE_ACCESS)
                .claim(CLAIM_SESSION, sessionId)
                .build();
        String value = jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        return new AccessToken(value, expiresAt, lifetime.toSeconds());
    }
}
