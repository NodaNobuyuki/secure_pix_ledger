package dev.carlosnobuyuki.bank.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RefreshSessionTest {

  private static final Instant LOGIN = Instant.parse("2026-12-23T12:00:00Z");

  private final RefreshSession session =
      RefreshSession.start(
          UUID.randomUUID(), UUID.randomUUID(), LoginMethod.PASSWORD, LOGIN, Duration.ofHours(12));

  @Test
  void isActiveUntilItsAbsoluteLifetimeEnds() {
    assertThat(session.expiresAt()).isEqualTo(LOGIN.plus(Duration.ofHours(12)));
    assertThat(session.isActiveAt(LOGIN)).isTrue();
    assertThat(session.isActiveAt(session.expiresAt().minusMillis(1))).isTrue();
    assertThat(session.isActiveAt(session.expiresAt())).isFalse();
  }

  @Test
  void aTokenExpiresWithTheIdleTimeoutOrTheSessionWhicheverIsFirst() {
    Duration idle = Duration.ofMinutes(30);

    assertThat(session.tokenExpiry(LOGIN, idle)).isEqualTo(LOGIN.plus(idle));
    assertThat(session.tokenExpiry(session.expiresAt().minusSeconds(600), idle))
        .isEqualTo(session.expiresAt());
  }

  @Test
  void isNotActiveOnceRevoked() {
    RefreshSession revoked =
        new RefreshSession(
            session.id(),
            session.userId(),
            session.loginMethod(),
            session.createdAt(),
            session.expiresAt(),
            true);

    assertThat(revoked.isActiveAt(LOGIN)).isFalse();
  }
}
