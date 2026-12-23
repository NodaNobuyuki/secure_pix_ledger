package dev.carlosnobuyuki.bank.domain.auth;

/** Why a session ended before it expired (ADR-0016). */
public enum RevokeReason {
  /** The user logged out of this session. */
  LOGOUT,
  /** The user logged out everywhere. */
  LOGOUT_ALL,
  /** A used refresh token came back, so someone holds a stolen copy. */
  REUSE
}
