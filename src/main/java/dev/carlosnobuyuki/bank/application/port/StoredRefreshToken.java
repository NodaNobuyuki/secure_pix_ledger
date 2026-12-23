package dev.carlosnobuyuki.bank.application.port;

import dev.carlosnobuyuki.bank.domain.auth.RefreshSession;
import java.time.Instant;
import java.util.Objects;

/** What storage knows about a refresh token: its session and when it expires (ADR-0016). */
public record StoredRefreshToken(RefreshSession session, Instant expiresAt) {

  public StoredRefreshToken {
    Objects.requireNonNull(session, "session");
    Objects.requireNonNull(expiresAt, "expiresAt");
  }
}
