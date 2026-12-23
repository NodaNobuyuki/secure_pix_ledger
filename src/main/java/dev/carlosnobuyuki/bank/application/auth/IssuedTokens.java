package dev.carlosnobuyuki.bank.application.auth;

import dev.carlosnobuyuki.bank.application.port.AccessToken;
import dev.carlosnobuyuki.bank.domain.auth.RefreshToken;
import java.time.Duration;
import java.util.Objects;

/**
 * What a client gets from a login or a refresh (ADR-0016). This is the only moment the refresh
 * token exists in plaintext here. Both tokens hide themselves in {@link #toString()}.
 */
public record IssuedTokens(
    AccessToken accessToken, RefreshToken refreshToken, Duration refreshExpiresIn) {

  public IssuedTokens {
    Objects.requireNonNull(accessToken, "accessToken");
    Objects.requireNonNull(refreshToken, "refreshToken");
    Objects.requireNonNull(refreshExpiresIn, "refreshExpiresIn");
  }
}
