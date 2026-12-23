package dev.carlosnobuyuki.bank.application.auth;

/**
 * A refresh was refused. Deliberately says nothing about why: whether a token is unknown, expired,
 * used or revoked would only help someone probing stolen tokens (ADR-0016).
 */
public class InvalidRefreshTokenException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public InvalidRefreshTokenException() {
    super("invalid refresh token");
  }
}
