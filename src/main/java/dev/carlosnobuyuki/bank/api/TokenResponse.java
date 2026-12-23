package dev.carlosnobuyuki.bank.api;

import dev.carlosnobuyuki.bank.application.auth.IssuedTokens;

/**
 * OAuth-style token response (RFC 6749 section 5.1) of a login or a refresh; both lifetimes are in
 * seconds.
 */
record TokenResponse(
    String accessToken,
    String tokenType,
    long expiresIn,
    String refreshToken,
    long refreshExpiresIn) {

  static TokenResponse from(IssuedTokens tokens) {
    return new TokenResponse(
        tokens.accessToken().value(),
        "Bearer",
        tokens.accessToken().expiresIn().toSeconds(),
        tokens.refreshToken().value(),
        tokens.refreshExpiresIn().toSeconds());
  }

  // Whoever holds these tokens acts as the user until they expire, so they must not reach a log.
  @Override
  public String toString() {
    return "TokenResponse[accessToken=***, tokenType="
        + tokenType
        + ", expiresIn="
        + expiresIn
        + ", refreshToken=***, refreshExpiresIn="
        + refreshExpiresIn
        + "]";
  }
}
