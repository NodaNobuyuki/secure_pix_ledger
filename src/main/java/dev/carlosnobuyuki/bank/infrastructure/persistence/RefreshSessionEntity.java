package dev.carlosnobuyuki.bank.infrastructure.persistence;

import dev.carlosnobuyuki.bank.domain.auth.LoginMethod;
import dev.carlosnobuyuki.bank.domain.auth.RefreshSession;
import dev.carlosnobuyuki.bank.domain.auth.RevokeReason;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

// Only the revocation columns are updatable, matching the grants in V6 (ADR-0012), and only the
// conditional queries in RefreshSessionJpaRepository write them.
@Entity
@Table(name = "refresh_sessions")
class RefreshSessionEntity {

  @Id private UUID id;

  @Column(name = "user_id", nullable = false, updatable = false)
  private UUID userId;

  @Enumerated(EnumType.STRING)
  @Column(name = "amr", nullable = false, updatable = false)
  private LoginMethod loginMethod;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "expires_at", nullable = false, updatable = false)
  private Instant expiresAt;

  @Column(name = "revoked_at")
  private Instant revokedAt;

  @Enumerated(EnumType.STRING)
  @Column(name = "revoke_reason")
  private RevokeReason revokeReason;

  protected RefreshSessionEntity() {
    // for JPA
  }

  static RefreshSessionEntity from(RefreshSession session) {
    RefreshSessionEntity entity = new RefreshSessionEntity();
    entity.id = session.id();
    entity.userId = session.userId();
    entity.loginMethod = session.loginMethod();
    entity.createdAt = session.createdAt();
    entity.expiresAt = session.expiresAt();
    return entity;
  }

  RefreshSession toDomain() {
    return new RefreshSession(id, userId, loginMethod, createdAt, expiresAt, revokedAt != null);
  }
}
