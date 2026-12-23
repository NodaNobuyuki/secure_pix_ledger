package dev.carlosnobuyuki.bank.domain.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One login and the chain of refresh tokens that keeps it alive (ADR-0016).
 *
 * @param expiresAt when the session ends however active it is; refreshing never moves it
 */
public record RefreshSession(
    UUID id,
    UUID userId,
    LoginMethod loginMethod,
    Instant createdAt,
    Instant expiresAt,
    boolean revoked) {

  public RefreshSession {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(userId, "userId");
    Objects.requireNonNull(loginMethod, "loginMethod");
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(expiresAt, "expiresAt");
  }

  /** A new session for a user who just logged in. */
  public static RefreshSession start(
      UUID id, UUID userId, LoginMethod loginMethod, Instant now, Duration maxLifetime) {
    return new RefreshSession(id, userId, loginMethod, now, now.plus(maxLifetime), false);
  }

  public boolean isActiveAt(Instant now) {
    return !revoked && now.isBefore(expiresAt);
  }

  /** When a refresh token issued now expires: after the idle timeout, or with the session. */
  public Instant tokenExpiry(Instant now, Duration idleTimeout) {
    Instant idleExpiry = now.plus(idleTimeout);
    return idleExpiry.isBefore(expiresAt) ? idleExpiry : expiresAt;
  }
}
