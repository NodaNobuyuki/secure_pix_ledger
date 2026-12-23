package dev.carlosnobuyuki.bank.application.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.carlosnobuyuki.bank.application.port.AccessToken;
import dev.carlosnobuyuki.bank.application.port.AccessTokenIssuer;
import dev.carlosnobuyuki.bank.application.port.PasswordHasher;
import dev.carlosnobuyuki.bank.domain.auth.LoginMethod;
import dev.carlosnobuyuki.bank.domain.auth.Password;
import dev.carlosnobuyuki.bank.domain.auth.PasswordHash;
import dev.carlosnobuyuki.bank.domain.auth.User;
import dev.carlosnobuyuki.bank.domain.auth.Username;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LoginServiceTest {

  private static final String PASSWORD = "correct horse battery";

  private final InMemoryUsers users = new InMemoryUsers();
  private final FakeHasher hasher = new FakeHasher();
  private final List<User> issuedFor = new ArrayList<>();
  private final AccessTokenIssuer tokens =
      (user, method) -> {
        assertThat(method).isEqualTo(LoginMethod.PASSWORD);
        issuedFor.add(user);
        return new AccessToken("token-for-" + user.id(), Duration.ofMinutes(10));
      };

  private final InMemoryRefreshSessions stored = new InMemoryRefreshSessions();
  private final SessionService sessions =
      new SessionService(
          stored,
          users,
          tokens,
          Clock.fixed(Instant.parse("2026-10-29T12:00:00Z"), ZoneOffset.UTC),
          Duration.ofMinutes(30),
          Duration.ofHours(12));

  private final LoginService login = new LoginService(users, hasher, sessions);

  private final User alice =
      User.register(
          UUID.randomUUID(),
          Username.parse("alice"),
          hasher.hash(new Password(PASSWORD)),
          Instant.parse("2026-10-29T12:00:00Z"));

  @Test
  void opensASessionForTheRightPassword() {
    users.add(alice);

    IssuedTokens tokens = login.login("alice", PASSWORD);

    assertThat(tokens.accessToken().value()).isEqualTo("token-for-" + alice.id());
    assertThat(issuedFor).containsExactly(alice);
    assertThat(stored.tokenHashes()).containsExactly(tokens.refreshToken().hash());
  }

  @Test
  void usernameIsCaseInsensitive() {
    users.add(alice);

    login.login("ALICE", PASSWORD);

    assertThat(issuedFor).containsExactly(alice);
  }

  @Test
  void wrongPasswordIsRejected() {
    users.add(alice);

    assertThatThrownBy(() -> login.login("alice", "wrong horse battery"))
        .isInstanceOf(InvalidCredentialsException.class);
    assertThat(issuedFor).isEmpty();
    assertThat(stored.sessions).isEmpty();
  }

  @Test
  void unknownUsernameStillPaysForOneHash() {
    // Same work as a wrong password, so timing does not reveal that "bob" does not exist.
    assertThatThrownBy(() -> login.login("bob", PASSWORD))
        .isInstanceOf(InvalidCredentialsException.class);

    assertThat(hasher.checked).hasSize(1);
    assertThat(hasher.checked.getFirst()).isNotNull().isNotEqualTo(alice.passwordHash());
    assertThat(issuedFor).isEmpty();
  }

  @Test
  void theDummyHashComesFromTheLiveHasher() {
    // Its parameters then always match real hashes, which is what keeps the timing equal.
    FakeHasher fresh = new FakeHasher();

    new LoginService(users, fresh, sessions);

    assertThat(fresh.hashed).hasSize(1);
  }

  @Test
  void inputThatCouldNeverBeRegisteredIsRejectedWithoutTouchingStorage() {
    users.add(alice);

    for (String[] input :
        new String[][] {{"<script>", PASSWORD}, {"al", PASSWORD}, {"alice", "short"}}) {
      assertThatThrownBy(() -> login.login(input[0], input[1]))
          .isInstanceOf(InvalidCredentialsException.class);
    }
    assertThat(users.lookups).isZero();
    assertThat(hasher.checked).isEmpty();
  }

  @Test
  void theExceptionNeverSaysWhy() {
    users.add(alice);

    String unknown = message(() -> login.login("bob", PASSWORD));
    String wrong = message(() -> login.login("alice", "wrong horse battery"));
    String malformed = message(() -> login.login("<script>", PASSWORD));

    assertThat(unknown).isEqualTo(wrong).isEqualTo(malformed);
  }

  private static String message(Runnable call) {
    try {
      call.run();
    } catch (InvalidCredentialsException e) {
      return e.getMessage();
    }
    throw new AssertionError("expected InvalidCredentialsException");
  }

  // Reversible on purpose: the tests care which hash was compared, not about real hashing.
  private static final class FakeHasher implements PasswordHasher {

    final List<Password> hashed = new ArrayList<>();
    final List<PasswordHash> checked = new ArrayList<>();

    @Override
    public PasswordHash hash(Password password) {
      hashed.add(password);
      return new PasswordHash("{fake}" + password.value());
    }

    @Override
    public boolean matches(Password password, PasswordHash hash) {
      checked.add(hash);
      return hash.encoded().equals("{fake}" + password.value());
    }
  }
}
