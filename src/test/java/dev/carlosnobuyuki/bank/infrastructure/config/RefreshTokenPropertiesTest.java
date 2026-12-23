package dev.carlosnobuyuki.bank.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNoException;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class RefreshTokenPropertiesTest {

  private static final Duration IDLE = Duration.ofMinutes(30);
  private static final Duration MAX = Duration.ofHours(12);

  @Test
  void acceptsAnIdleTimeoutUpToTheMaximumLifetime() {
    assertThatNoException().isThrownBy(() -> new RefreshTokenProperties(IDLE, MAX));
    assertThatNoException().isThrownBy(() -> new RefreshTokenProperties(MAX, MAX));
  }

  @Test
  void rejectsLifetimesThatMakeNoSense() {
    for (Duration bad : new Duration[] {null, Duration.ZERO, Duration.ofMinutes(-1)}) {
      assertThatIllegalArgumentException()
          .isThrownBy(() -> new RefreshTokenProperties(bad, MAX))
          .withMessageContaining("app.auth.refresh.idle-timeout");
      assertThatIllegalArgumentException()
          .isThrownBy(() -> new RefreshTokenProperties(IDLE, bad))
          .withMessageContaining("app.auth.refresh.max-lifetime");
    }
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new RefreshTokenProperties(MAX, IDLE))
        .withMessageContaining("must not exceed");
  }
}
