package dev.carlosnobuyuki.bank.application.port;

import dev.carlosnobuyuki.bank.domain.auth.LoginMethod;
import dev.carlosnobuyuki.bank.domain.auth.User;

/** Issues short-lived access tokens to users who have proven who they are (ADR-0014). */
public interface AccessTokenIssuer {

  /** The token records how the session was opened, not how it was last refreshed (ADR-0016). */
  AccessToken issue(User user, LoginMethod loginMethod);
}
