package dev.carlosnobuyuki.bank.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Lifetimes of refresh tokens and their sessions (ADR-0016), bound from {@code app.auth.refresh.*}.
 * Values that make no sense stop the application from starting.
 *
 * @param idleTimeout how long a refresh token stays valid if it is not used
 * @param maxLifetime how long a session lasts after login, however active it is
 */
@ConfigurationProperties("app.auth.refresh")
record RefreshTokenProperties(Duration idleTimeout, Duration maxLifetime) {

  RefreshTokenProperties {
    requirePositive(idleTimeout, "app.auth.refresh.idle-timeout");
    requirePositive(maxLifetime, "app.auth.refresh.max-lifetime");
    if (idleTimeout.compareTo(maxLifetime) > 0) {
      throw new IllegalArgumentException(
          "app.auth.refresh.idle-timeout must not exceed app.auth.refresh.max-lifetime");
    }
  }

  private static void requirePositive(Duration value, String property) {
    if (value == null || !value.isPositive()) {
      throw new IllegalArgumentException(property + " must be a positive duration");
    }
  }
}
