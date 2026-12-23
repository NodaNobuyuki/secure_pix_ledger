package dev.carlosnobuyuki.bank.application.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.carlosnobuyuki.bank.application.port.AccessToken;
import dev.carlosnobuyuki.bank.domain.auth.LoginMethod;
import dev.carlosnobuyuki.bank.domain.auth.PasswordHash;
import dev.carlosnobuyuki.bank.domain.auth.RefreshToken;
import dev.carlosnobuyuki.bank.domain.auth.RevokeReason;
import dev.carlosnobuyuki.bank.domain.auth.Role;
import dev.carlosnobuyuki.bank.domain.auth.User;
import dev.carlosnobuyuki.bank.domain.auth.Username;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The rules of ADR-0016 with time under control. What commits is up to the database tests. */
class SessionServiceTest {

  private record Issued(User user, LoginMethod method) {}

  private final InMemoryRefreshSessions stored = new InMemoryRefreshSessions();
  private final InMemoryUsers users = new InMemoryUsers();
  private final List<Issued> issued = new ArrayList<>();
  private Instant now = Instant.parse("2026-12-23T12:00:00Z");

  private final SessionService sessions =
      new SessionService(
          stored,
          users,
          (user, method) -> {
            issued.add(new Issued(user, method));
            return new AccessToken("access-" + issued.size(), Duration.ofMinutes(10));
          },
          new Clock() {
            @Override
            public Instant instant() {
              return now;
            }

            @Override
            public ZoneId getZone() {
              return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
              throw new UnsupportedOperationException();
            }
          },
          Duration.ofMinutes(30),
          Duration.ofHours(12));

  private final User alice = user(UUID.randomUUID(), Role.CUSTOMER);

  @Test
  void openingASessionStoresOnlyTheHashOfItsToken() {
    IssuedTokens tokens = open();

    assertThat(tokens.accessToken().value()).isEqualTo("access-1");
    assertThat(tokens.refreshExpiresIn()).isEqualTo(Duration.ofMinutes(30));
    assertThat(stored.tokenHashes()).containsExactly(tokens.refreshToken().hash());
    assertThat(issued).containsExactly(new Issued(alice, LoginMethod.PASSWORD));
  }

  @Test
  void refreshingReplacesTheTokenWithinTheSameSession() {
    IssuedTokens first = open();
    IssuedTokens second = sessions.refresh(first.refreshToken());

    assertThat(second.refreshToken()).isNotEqualTo(first.refreshToken());
    assertThat(second.accessToken().value()).isEqualTo("access-2");
    assertThat(stored.sessions).hasSize(1);
    // The chain goes on: the replacement works too.
    assertThat(sessions.refresh(second.refreshToken()).refreshToken())
        .isNotEqualTo(second.refreshToken());
  }

  @Test
  void refreshingUsesTheCurrentRoleAndTheOriginalLoginMethod() {
    IssuedTokens tokens = open();
    User promoted = user(alice.id(), Role.ADMIN);

    sessions.refresh(tokens.refreshToken());

    assertThat(issued.getLast()).isEqualTo(new Issued(promoted, LoginMethod.PASSWORD));
  }

  @Test
  void aTokenExpiresAfterThirtyIdleMinutes() {
    RefreshToken token = open().refreshToken();
    now = now.plus(Duration.ofMinutes(30)).minusMillis(1);
    RefreshToken next = sessions.refresh(token).refreshToken();

    now = now.plus(Duration.ofMinutes(30));

    assertRefused(next);
    assertThat(stored.revoked).isEmpty();
  }

  @Test
  void aSessionEndsAfterTwelveHoursHoweverActive() {
    Instant login = now;
    IssuedTokens tokens = open();
    for (int minutes = 25; minutes <= 700; minutes += 25) {
      now = login.plus(Duration.ofMinutes(minutes));
      tokens = sessions.refresh(tokens.refreshToken());
    }

    // 11 h 50 min in, the next token is capped at what the session has left.
    now = login.plus(Duration.ofMinutes(710));
    tokens = sessions.refresh(tokens.refreshToken());
    assertThat(tokens.refreshExpiresIn()).isEqualTo(Duration.ofMinutes(10));

    now = login.plus(Duration.ofHours(12));
    assertRefused(tokens.refreshToken());
  }

  @Test
  void reuseEndsTheSessionForWhoeverHoldsTheNewTokenToo() {
    RefreshToken stolen = open().refreshToken();
    RefreshToken current = sessions.refresh(stolen).refreshToken();

    assertRefused(stolen);

    assertThat(stored.revoked).containsValue(RevokeReason.REUSE);
    assertRefused(current);
  }

  @Test
  void reuseLeavesTheUsersOtherSessionsAlone() {
    RefreshToken stolen = open().refreshToken();
    RefreshToken otherDevice = open().refreshToken();
    sessions.refresh(stolen);

    assertRefused(stolen);

    assertThat(sessions.refresh(otherDevice)).isNotNull();
  }

  @Test
  void aUsedTokenOfASessionAlreadyOverIsNotReuse() {
    RefreshToken used = open().refreshToken();
    sessions.refresh(used);
    now = now.plus(Duration.ofHours(12));

    assertRefused(used);

    assertThat(stored.revoked).isEmpty();
  }

  @Test
  void anUnknownTokenIsRefused() {
    open();

    assertRefused(RefreshToken.random());

    assertThat(stored.revoked).isEmpty();
  }

  @Test
  void loggingOutEndsOnlyThatSession() {
    RefreshToken here = open().refreshToken();
    RefreshToken otherDevice = open().refreshToken();

    sessions.logout(here);

    assertRefused(here);
    assertThat(stored.revoked).hasSize(1).containsValue(RevokeReason.LOGOUT);
    assertThat(sessions.refresh(otherDevice)).isNotNull();
  }

  @Test
  void anyTokenOfTheSessionCanLogItOut() {
    // A client that lost a refresh response only has the old token, and still gets to log out.
    RefreshToken used = open().refreshToken();
    RefreshToken current = sessions.refresh(used).refreshToken();

    sessions.logout(used);

    assertRefused(current);
    assertThat(stored.revoked).containsValue(RevokeReason.LOGOUT);
  }

  @Test
  void usingATokenAfterLogoutIsNotReuse() {
    RefreshToken used = open().refreshToken();
    sessions.refresh(used);
    sessions.logout(used);

    assertRefused(used);

    assertThat(stored.revoked).hasSize(1).containsValue(RevokeReason.LOGOUT);
  }

  @Test
  void loggingOutWithAnUnknownTokenDoesNothing() {
    RefreshToken token = open().refreshToken();

    sessions.logout(RefreshToken.random());

    assertThat(sessions.refresh(token)).isNotNull();
  }

  @Test
  void loggingOutEverywhereEndsAllSessionsOfThatUserOnly() {
    RefreshToken phone = open().refreshToken();
    RefreshToken laptop = open().refreshToken();
    User bob = user(UUID.randomUUID(), Role.CUSTOMER);
    RefreshToken bobs = sessions.open(bob, LoginMethod.PASSWORD).refreshToken();

    sessions.logoutAll(alice.id());

    assertRefused(phone);
    assertRefused(laptop);
    assertThat(sessions.refresh(bobs)).isNotNull();
    // It ends the sessions there are, not the ability to log in again.
    assertThat(sessions.refresh(open().refreshToken())).isNotNull();
  }

  private IssuedTokens open() {
    return sessions.open(alice, LoginMethod.PASSWORD);
  }

  private void assertRefused(RefreshToken token) {
    int before = issued.size();
    assertThatThrownBy(() -> sessions.refresh(token))
        .isInstanceOf(InvalidRefreshTokenException.class)
        .hasMessage("invalid refresh token");
    assertThat(issued).hasSize(before);
  }

  private User user(UUID id, Role role) {
    User user =
        User.restore(id, Username.parse("alice"), new PasswordHash("{fake}x"), role, Instant.EPOCH);
    users.add(user);
    return user;
  }
}
