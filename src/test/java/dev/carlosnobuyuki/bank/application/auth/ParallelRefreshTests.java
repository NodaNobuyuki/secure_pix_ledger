package dev.carlosnobuyuki.bank.application.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.carlosnobuyuki.bank.AuthFixture;
import dev.carlosnobuyuki.bank.AuthFixture.LoggedIn;
import dev.carlosnobuyuki.bank.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** A thief and the real client refreshing with the same token at the same moment (ADR-0016). */
@IntegrationTest
class ParallelRefreshTests {

  private static final int REQUESTS = 20;

  @Autowired SessionService sessions;
  @Autowired AuthFixture auth;
  @Autowired JdbcTemplate jdbc;

  @Test
  void oneTokenRefreshedInParallelYieldsOneSuccessorAndEndsTheSession() throws Exception {
    LoggedIn user = auth.newCustomer();
    CountDownLatch start = new CountDownLatch(1);
    List<Future<IssuedTokens>> pending = new ArrayList<>();
    List<IssuedTokens> winners = new ArrayList<>();
    List<Throwable> refusals = new ArrayList<>();

    try (ExecutorService pool = Executors.newFixedThreadPool(REQUESTS)) {
      for (int i = 0; i < REQUESTS; i++) {
        pending.add(
            pool.submit(
                () -> {
                  start.await();
                  return sessions.refresh(user.refreshToken());
                }));
      }
      start.countDown();
      for (Future<IssuedTokens> future : pending) {
        try {
          winners.add(future.get(30, TimeUnit.SECONDS));
        } catch (ExecutionException e) {
          refusals.add(e.getCause());
        }
      }
    }

    assertThat(winners).hasSize(1);
    assertThat(refusals)
        .hasSize(REQUESTS - 1)
        .allSatisfy(e -> assertThat(e).isInstanceOf(InvalidRefreshTokenException.class));
    assertThat(
            jdbc.queryForList(
                "SELECT revoke_reason FROM refresh_sessions WHERE user_id = ?",
                String.class,
                user.id()))
        .containsExactly("REUSE");
    // Strict: whoever won cannot go on either, since nobody can tell which one was the thief.
    assertThatThrownBy(() -> sessions.refresh(winners.getFirst().refreshToken()))
        .isInstanceOf(InvalidRefreshTokenException.class);
  }
}
