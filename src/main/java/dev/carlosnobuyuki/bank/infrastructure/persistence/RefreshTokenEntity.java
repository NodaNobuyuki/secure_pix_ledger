package dev.carlosnobuyuki.bank.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

// Only used_at is updatable, matching the grants in V6 (ADR-0012), and only the conditional query
// in RefreshTokenJpaRepository writes it.
@Entity
@Table(name = "refresh_tokens")
class RefreshTokenEntity {

  @Id
  @JdbcTypeCode(SqlTypes.CHAR)
  @Column(name = "token_hash", length = 64)
  private String tokenHash;

  @Column(name = "session_id", nullable = false, updatable = false)
  private UUID sessionId;

  @Column(name = "issued_at", nullable = false, updatable = false)
  private Instant issuedAt;

  @Column(name = "expires_at", nullable = false, updatable = false)
  private Instant expiresAt;

  @Column(name = "used_at")
  private Instant usedAt;

  protected RefreshTokenEntity() {
    // for JPA
  }

  RefreshTokenEntity(UUID sessionId, String tokenHash, Instant issuedAt, Instant expiresAt) {
    this.sessionId = sessionId;
    this.tokenHash = tokenHash;
    this.issuedAt = issuedAt;
    this.expiresAt = expiresAt;
  }

  UUID sessionId() {
    return sessionId;
  }

  Instant expiresAt() {
    return expiresAt;
  }
}
