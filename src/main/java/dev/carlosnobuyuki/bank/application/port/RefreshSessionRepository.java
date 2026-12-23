package dev.carlosnobuyuki.bank.application.port;

import dev.carlosnobuyuki.bank.domain.auth.RefreshSession;
import dev.carlosnobuyuki.bank.domain.auth.RevokeReason;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Storage for login sessions and their refresh tokens (ADR-0016). Every method must run inside the
 * caller's transaction. Tokens arrive here already hashed, so storage never sees one in plaintext.
 */
public interface RefreshSessionRepository {

  void add(RefreshSession session);

  void addToken(UUID sessionId, String tokenHash, Instant issuedAt, Instant expiresAt);

  /**
   * Marks a token used unless it already is. Of several concurrent calls for one token, exactly one
   * returns true; the others wait for its transaction to finish first.
   *
   * @return false if the token was already used or does not exist
   */
  boolean markUsed(String tokenHash, Instant now);

  Optional<StoredRefreshToken> findByTokenHash(String tokenHash);

  /**
   * Ends a session unless it was already revoked, in which case the first reason stands.
   *
   * @return whether this call is the one that ended it
   */
  boolean revoke(UUID sessionId, RevokeReason reason, Instant now);

  /** Ends every session of the user that is neither revoked nor expired. */
  void revokeAll(UUID userId, RevokeReason reason, Instant now);
}
