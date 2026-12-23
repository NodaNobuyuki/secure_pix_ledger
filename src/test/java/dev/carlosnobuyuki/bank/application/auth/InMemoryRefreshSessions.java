package dev.carlosnobuyuki.bank.application.auth;

import dev.carlosnobuyuki.bank.application.port.RefreshSessionRepository;
import dev.carlosnobuyuki.bank.application.port.StoredRefreshToken;
import dev.carlosnobuyuki.bank.domain.auth.RefreshSession;
import dev.carlosnobuyuki.bank.domain.auth.RevokeReason;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Follows the port's contract; that PostgreSQL does too is what JpaRepositoriesTests proves. */
final class InMemoryRefreshSessions implements RefreshSessionRepository {

  private record Token(UUID sessionId, Instant expiresAt) {}

  final Map<UUID, RefreshSession> sessions = new HashMap<>();
  final Map<UUID, RevokeReason> revoked = new HashMap<>();
  private final Map<String, Token> tokens = new HashMap<>();
  private final Set<String> used = new HashSet<>();

  @Override
  public void add(RefreshSession session) {
    sessions.put(session.id(), session);
  }

  @Override
  public void addToken(UUID sessionId, String tokenHash, Instant issuedAt, Instant expiresAt) {
    tokens.put(tokenHash, new Token(sessionId, expiresAt));
  }

  Set<String> tokenHashes() {
    return tokens.keySet();
  }

  @Override
  public boolean markUsed(String tokenHash, Instant now) {
    return tokens.containsKey(tokenHash) && used.add(tokenHash);
  }

  @Override
  public Optional<StoredRefreshToken> findByTokenHash(String tokenHash) {
    return Optional.ofNullable(tokens.get(tokenHash))
        .map(token -> new StoredRefreshToken(session(token.sessionId()), token.expiresAt()));
  }

  @Override
  public boolean revoke(UUID sessionId, RevokeReason reason, Instant now) {
    return revoked.putIfAbsent(sessionId, reason) == null;
  }

  @Override
  public void revokeAll(UUID userId, RevokeReason reason, Instant now) {
    sessions.keySet().stream()
        .map(this::session)
        .filter(session -> session.userId().equals(userId) && session.isActiveAt(now))
        .forEach(session -> revoke(session.id(), reason, now));
  }

  private RefreshSession session(UUID id) {
    RefreshSession stored = sessions.get(id);
    return new RefreshSession(
        stored.id(),
        stored.userId(),
        stored.loginMethod(),
        stored.createdAt(),
        stored.expiresAt(),
        revoked.containsKey(id));
  }
}
