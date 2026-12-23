package dev.carlosnobuyuki.bank.infrastructure.persistence;

import dev.carlosnobuyuki.bank.application.port.RefreshSessionRepository;
import dev.carlosnobuyuki.bank.application.port.StoredRefreshToken;
import dev.carlosnobuyuki.bank.domain.auth.RefreshSession;
import dev.carlosnobuyuki.bank.domain.auth.RevokeReason;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
class JpaRefreshSessionRepository implements RefreshSessionRepository {

  private final RefreshSessionJpaRepository sessions;
  private final RefreshTokenJpaRepository tokens;
  private final EntityManager entityManager;

  JpaRefreshSessionRepository(
      RefreshSessionJpaRepository sessions,
      RefreshTokenJpaRepository tokens,
      EntityManager entityManager) {
    this.sessions = sessions;
    this.tokens = tokens;
    this.entityManager = entityManager;
  }

  @Override
  public void add(RefreshSession session) {
    entityManager.persist(RefreshSessionEntity.from(session));
  }

  @Override
  public void addToken(UUID sessionId, String tokenHash, Instant issuedAt, Instant expiresAt) {
    entityManager.persist(new RefreshTokenEntity(sessionId, tokenHash, issuedAt, expiresAt));
  }

  @Override
  public boolean markUsed(String tokenHash, Instant now) {
    return tokens.markUsed(tokenHash, now) == 1;
  }

  @Override
  public Optional<StoredRefreshToken> findByTokenHash(String tokenHash) {
    return tokens
        .findById(tokenHash)
        .map(
            token ->
                new StoredRefreshToken(
                    // The foreign key guarantees the session exists.
                    sessions.findById(token.sessionId()).orElseThrow().toDomain(),
                    token.expiresAt()));
  }

  @Override
  public boolean revoke(UUID sessionId, RevokeReason reason, Instant now) {
    return sessions.revoke(sessionId, reason, now) == 1;
  }

  @Override
  public void revokeAll(UUID userId, RevokeReason reason, Instant now) {
    sessions.revokeActiveByUser(userId, reason, now);
  }
}
