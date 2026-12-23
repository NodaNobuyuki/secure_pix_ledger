package dev.carlosnobuyuki.bank.api;

import jakarta.validation.constraints.NotNull;

/**
 * Body of {@code POST /auth/refresh} and {@code POST /auth/logout}. The format is not checked here:
 * a malformed token gets the same answer as any other token that does not work, not a 400
 * (ADR-0016).
 */
record RefreshTokenRequest(@NotNull String refreshToken) {

  // Records print every field by default; a logged request must never show the token.
  @Override
  public String toString() {
    return "RefreshTokenRequest[refreshToken=***]";
  }
}
