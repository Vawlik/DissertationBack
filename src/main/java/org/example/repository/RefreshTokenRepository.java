package org.example.repository;

import org.example.model.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /** Действующие (не отозванные) токены сессии. */
    List<RefreshToken> findByFamilyIdAndRevokedAtIsNull(String familyId);

    /** Сессия активна, пока в ней есть хотя бы один неотозванный и неистёкший токен. */
    boolean existsByFamilyIdAndRevokedAtIsNullAndExpiresAtAfter(String familyId, Instant now);

    boolean existsByTokenHashAndRevokedAtIsNull(String tokenHash);

    long deleteByExpiresAtBefore(Instant instant);
}
