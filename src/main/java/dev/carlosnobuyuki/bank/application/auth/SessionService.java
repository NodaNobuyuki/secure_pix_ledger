package dev.carlosnobuyuki.bank.application.auth;

import dev.carlosnobuyuki.bank.application.port.AccessToken;
import dev.carlosnobuyuki.bank.application.port.AccessTokenIssuer;
import dev.carlosnobuyuki.bank.application.port.RefreshSessionRepository;
import dev.carlosnobuyuki.bank.application.port.StoredRefreshToken;
import dev.carlosnobuyuki.bank.application.port.UserRepository;
import dev.carlosnobuyuki.bank.domain.auth.LoginMethod;
import dev.carlosnobuyuki.bank.domain.auth.RefreshSession;
import dev.carlosnobuyuki.bank.domain.auth.RefreshToken;
import dev.carlosnobuyuki.bank.domain.auth.RevokeReason;
import dev.carlosnobuyuki.bank.domain.auth.User;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

/** Login sessions: a chain of refresh tokens, each good for one use (ADR-0016). */
public class SessionService {

  private static final Logger log = LoggerFactory.getLogger(SessionService.class);

  private final RefreshSessionRepository sessions;
  private final UserRepository users;
  private final AccessTokenIssuer accessTokens;
  private final Clock clock;
  private final Duration idleTimeout;
  private final Duration maxLifetime;

  public SessionService(
      RefreshSessionRepository sessions,
      UserRepository users,
      AccessTokenIssuer accessTokens,
      Clock clock,
      Duration idleTimeout,
      Duration maxLifetime) {
    this.sessions = sessions;
    this.users = users;
    this.accessTokens = accessTokens;
    this.clock = clock;
    this.idleTimeout = idleTimeout;
    this.maxLifetime = maxLifetime;
  }

  /** Starts a session for a user who has just proven who they are. */
  @Transactional
  public IssuedTokens open(User user, LoginMethod loginMethod) {
    Instant now = now();
    RefreshSession session =
        RefreshSession.start(UUID.randomUUID(), user.id(), loginMethod, now, maxLifetime);
    sessions.add(session);
    return issue(session, user, now);
  }

  /**
   * Trades a refresh token for a new pair of tokens. A token that was already used ends its
   * session, because either the caller or whoever used it first stole it.
   *
   * <p>A refusal still commits: rolling back would undo the revocation, and the thief's token would
   * keep working. Any other failure does roll back, so an error on our side leaves the token usable
   * for a retry.
   *
   * @throws InvalidRefreshTokenException if the token is unknown, expired, already used, or belongs
   *     to a session that is over
   */
  @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
  public IssuedTokens refresh(RefreshToken token) {
    Instant now = now();
    String hash = token.hash();
    // Write before reading: of several requests with this token, the database lets one through.
    boolean firstUse = sessions.markUsed(hash, now);
    StoredRefreshToken stored =
        sessions.findByTokenHash(hash).orElseThrow(InvalidRefreshTokenException::new);
    RefreshSession session = stored.session();

    if (!session.isActiveAt(now)) {
      throw new InvalidRefreshTokenException();
    }
    if (!firstUse) {
      // False if a concurrent request with the same token got here first and already logged it.
      if (sessions.revoke(session.id(), RevokeReason.REUSE, now)) {
        log.warn(
            "Refresh token reuse: ended session {} of user {}", session.id(), session.userId());
      }
      throw new InvalidRefreshTokenException();
    }
    if (!now.isBefore(stored.expiresAt())) {
      throw new InvalidRefreshTokenException();
    }

    // Loaded again rather than remembered, so a changed role takes effect at the next refresh.
    // The foreign key guarantees the user exists.
    User user = users.findById(session.userId()).orElseThrow();
    return issue(session, user, now);
  }

  /**
   * Ends the session the token belongs to. Any of its tokens will do, even a used or expired one:
   * holding it is proof enough to end the session. An unknown token is ignored, and the caller is
   * not told (ADR-0016). Access tokens already issued stay valid until they expire.
   */
  @Transactional
  public void logout(RefreshToken token) {
    sessions
        .findByTokenHash(token.hash())
        .ifPresent(stored -> sessions.revoke(stored.session().id(), RevokeReason.LOGOUT, now()));
  }

  /** Ends every active session of the user, for a lost or shared device. */
  @Transactional
  public void logoutAll(UUID userId) {
    sessions.revokeAll(userId, RevokeReason.LOGOUT_ALL, now());
  }

  private IssuedTokens issue(RefreshSession session, User user, Instant now) {
    RefreshToken refreshToken = RefreshToken.random();
    Instant expiresAt = session.tokenExpiry(now, idleTimeout);
    sessions.addToken(session.id(), refreshToken.hash(), now, expiresAt);
    AccessToken accessToken = accessTokens.issue(user, session.loginMethod());
    return new IssuedTokens(accessToken, refreshToken, Duration.between(now, expiresAt));
  }

  // PostgreSQL stores microseconds.
  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MICROS);
  }
}
