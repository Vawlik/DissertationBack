package org.example.auth;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.model.RefreshToken;
import org.example.model.User;
import org.example.repository.RefreshTokenRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * Сеансы входа: пара «access-токен (JWT) + refresh-токен» и их жизненный цикл.
 * <p>
 * Access-токен короткоживущий и проверяется без состояния; refresh-токен —
 * непрозрачное случайное значение из 256 бит, которое хранится хешем (SHA-256)
 * и передаётся только в httpOnly-cookie. Схема обновления — ротация с
 * обнаружением переиспользования:
 * <ul>
 *   <li>каждое обновление выдаёт новый refresh-токен, прежний отзывается;</li>
 *   <li>повторное предъявление отозванного токена — признак кражи: отзывается вся сессия,
 *       а вместе с ней и все её access-токены (проверка claim {@code sid});</li>
 *   <li>льготное окно отличает параллельное обновление (две вкладки) от кражи:
 *       повторное предъявление сразу после ротации допустимо и не рвёт сессию;</li>
 *   <li>срок сессии абсолютный: ротация его не продлевает.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionService {

    /** Энтропия refresh-токена, байт. */
    private static final int REFRESH_TOKEN_BYTES = 32;

    private static final SecureRandom RANDOM = new SecureRandom();

    /** Выданная пара токенов: refresh-токен нужен в открытом виде только для cookie. */
    public record IssuedTokens(String accessToken, long expiresInSeconds, String username, String role,
                               String refreshToken, Instant refreshExpiresAt) {
    }

    private final RefreshTokenRepository refreshTokens;
    private final JwtTokenService jwtTokens;
    private final JwtProperties properties;

    /** Новая сессия после входа или регистрации. */
    @Transactional
    public IssuedTokens open(User user) {
        // Уборка истёкших записей: сессии с истёкшим сроком больше не защищают ничего
        refreshTokens.deleteByExpiresAtBefore(Instant.now());
        String sessionId = UUID.randomUUID().toString();
        Instant expiresAt = Instant.now().plus(Duration.ofDays(properties.getSessionDays()));
        return issue(user, sessionId, newRefreshToken(user, sessionId, expiresAt), expiresAt);
    }

    /**
     * Обновление сессии по refresh-токену: выдаётся новая пара токенов, предъявленный
     * refresh-токен отзывается.
     *
     * @throws InvalidRefreshTokenException токен неизвестен, истёк или переиспользован
     */
    @Transactional
    public IssuedTokens refresh(String refreshToken) {
        RefreshToken presented = refreshTokens.findByTokenHash(RefreshToken.hashOf(refreshToken))
                .orElseThrow(() -> new InvalidRefreshTokenException("Refresh-токен недействителен"));
        Instant now = Instant.now();
        if (presented.getExpiresAt().isBefore(now)) {
            throw new InvalidRefreshTokenException("Сессия истекла");
        }
        if (presented.getRevokedAt() != null && !isParallelRefresh(presented, now)) {
            // Токен уже был обменян, а его предъявляют снова: у легитимного клиента предыдущий
            // refresh-токен изъят — значит, копия попала к третьей стороне
            log.warn("Переиспользование refresh-токена: сессия {} пользователя {} отозвана",
                    presented.getFamilyId(), presented.getUser().getUsername());
            revoke(presented.getFamilyId());
            throw new InvalidRefreshTokenException("Refresh-токен уже использован — сессия отозвана");
        }

        User user = presented.getUser();
        String successor = newRefreshToken(user, presented.getFamilyId(), presented.getExpiresAt());
        if (presented.getRevokedAt() == null) {
            presented.setRevokedAt(now);
            presented.setReplacedByHash(RefreshToken.hashOf(successor));
        }
        return issue(user, presented.getFamilyId(), successor, presented.getExpiresAt());
    }

    /** Действительна ли сессия access-токена (не отозвана и не истекла) — проверка каждого запроса. */
    @Transactional(readOnly = true)
    public boolean isActive(String sessionId) {
        return refreshTokens.existsByFamilyIdAndRevokedAtIsNullAndExpiresAtAfter(sessionId, Instant.now());
    }

    /** Отзыв сессии по идентификатору из access-токена либо по предъявленному refresh-токену. */
    @Transactional
    public void revoke(String sessionId, String refreshToken) {
        String familyId = sessionId != null ? sessionId : familyIdOf(refreshToken);
        if (familyId != null) {
            revoke(familyId);
        }
    }

    /**
     * Повторное предъявление предыдущего токена сразу после ротации — параллельное
     * обновление (например, вторая вкладка): преемник ещё действует, льготное окно не истекло.
     */
    private boolean isParallelRefresh(RefreshToken presented, Instant now) {
        return presented.isRotated()
                && presented.getRevokedAt().plusSeconds(properties.getRefreshGraceSeconds()).isAfter(now)
                && refreshTokens.existsByTokenHashAndRevokedAtIsNull(presented.getReplacedByHash());
    }

    /** Сессия, к которой принадлежит refresh-токен; {@code null}, если токен неизвестен. */
    private String familyIdOf(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return null;
        }
        return refreshTokens.findByTokenHash(RefreshToken.hashOf(refreshToken))
                .map(RefreshToken::getFamilyId)
                .orElse(null);
    }

    private void revoke(String familyId) {
        Instant now = Instant.now();
        refreshTokens.findByFamilyIdAndRevokedAtIsNull(familyId)
                .forEach(token -> token.setRevokedAt(now));
    }

    private IssuedTokens issue(User user, String sessionId, String refreshToken, Instant refreshExpiresAt) {
        JwtTokenService.AccessToken access = jwtTokens.issue(user.getUsername(), user.getRole(), sessionId);
        return new IssuedTokens(access.value(), access.expiresInSeconds(), user.getUsername(), user.getRole(),
                refreshToken, refreshExpiresAt);
    }

    /** Случайный токен в Base64url; в базу попадает только его хеш. */
    private String newRefreshToken(User user, String sessionId, Instant expiresAt) {
        byte[] entropy = new byte[REFRESH_TOKEN_BYTES];
        RANDOM.nextBytes(entropy);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
        refreshTokens.save(RefreshToken.issue(user, RefreshToken.hashOf(token), sessionId, expiresAt));
        return token;
    }
}
