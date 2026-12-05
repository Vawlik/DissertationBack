package org.example.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

/**
 * Refresh-токен сессии — непрозрачное случайное значение, которое хранится только
 * в виде хеша SHA-256 (утечка базы не раскрывает токены). Токены одной сессии образуют
 * семейство ({@code familyId} — claim {@code sid} access-токенов сессии): при каждом
 * обновлении выдаётся новый токен, а предыдущий отзывается с пометкой преемника
 * (ротация). Предъявление отозванного токена вне льготного окна распознаётся как
 * переиспользование — признак компрометации, — и сессия отзывается целиком.
 */
@Entity
@Table(name = "refresh_tokens", indexes = {
        @Index(name = "idx_refresh_tokens_family", columnList = "family_id, revoked_at"),
        @Index(name = "idx_refresh_tokens_expires", columnList = "expires_at")
})
@Getter
@NoArgsConstructor
public class RefreshToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** SHA-256 от значения токена (16-ричная строка): открытое значение не хранится. */
    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** Идентификатор сессии — общий для всех токенов семейства. */
    @Column(name = "family_id", nullable = false, length = 36)
    private String familyId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Срок действия: абсолютный для сессии — ротация его не продлевает. */
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    /** Момент отзыва (ротация, выход из системы, обнаружение переиспользования). */
    @Setter
    @Column(name = "revoked_at")
    private Instant revokedAt;

    /** Хеш токена-преемника; заполнен, если отзыв выполнен ротацией. */
    @Setter
    @Column(name = "replaced_by_hash", length = 64)
    private String replacedByHash;

    private RefreshToken(User user, String tokenHash, String familyId, Instant expiresAt) {
        this.user = user;
        this.tokenHash = tokenHash;
        this.familyId = familyId;
        this.createdAt = Instant.now();
        this.expiresAt = expiresAt;
    }

    /** Новый токен семейства. */
    public static RefreshToken issue(User user, String tokenHash, String familyId, Instant expiresAt) {
        return new RefreshToken(user, tokenHash, familyId, expiresAt);
    }

    /** Хеш значения токена — единственная форма, в которой токен хранится. */
    public static String hashOf(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 гарантированно присутствует в JDK; недостижимо
            throw new IllegalStateException(e);
        }
    }

    /** Токен отозван ротацией, а не выходом из системы или обнаружением кражи. */
    public boolean isRotated() {
        return revokedAt != null && replacedByHash != null;
    }
}
