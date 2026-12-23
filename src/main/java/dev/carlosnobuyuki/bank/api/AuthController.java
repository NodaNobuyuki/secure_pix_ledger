package dev.carlosnobuyuki.bank.api;

import dev.carlosnobuyuki.bank.application.auth.InvalidRefreshTokenException;
import dev.carlosnobuyuki.bank.application.auth.IssuedTokens;
import dev.carlosnobuyuki.bank.application.auth.LoginService;
import dev.carlosnobuyuki.bank.application.auth.RegistrationService;
import dev.carlosnobuyuki.bank.application.auth.SessionService;
import dev.carlosnobuyuki.bank.domain.auth.RefreshToken;
import dev.carlosnobuyuki.bank.domain.auth.User;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
class AuthController {

  private final RegistrationService registration;
  private final LoginService login;
  private final SessionService sessions;

  AuthController(RegistrationService registration, LoginService login, SessionService sessions) {
    this.registration = registration;
    this.login = login;
    this.sessions = sessions;
  }

  /** Registers a customer (ADR-0013). There is no user resource to point a Location header at. */
  @PostMapping("/register")
  @ResponseStatus(HttpStatus.CREATED)
  RegistrationResponse register(@Valid @RequestBody RegisterRequest request) {
    User user = registration.register(request.username(), request.password());
    return RegistrationResponse.from(user);
  }

  /** Exchanges a username and password for an access and a refresh token (ADR-0014, ADR-0016). */
  @PostMapping("/login")
  ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest request) {
    return uncached(login.login(request.username(), request.password()));
  }

  /** Exchanges a refresh token for a new pair. Each refresh token works once (ADR-0016). */
  @PostMapping("/refresh")
  ResponseEntity<TokenResponse> refresh(@Valid @RequestBody RefreshTokenRequest request) {
    // Parsed out here, before the use case opens a transaction, so garbage costs no connection.
    RefreshToken token =
        RefreshToken.parse(request.refreshToken()).orElseThrow(InvalidRefreshTokenException::new);
    return uncached(sessions.refresh(token));
  }

  /** Ends the token's session. The answer never reveals whether there was one (ADR-0016). */
  @PostMapping("/logout")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void logout(@Valid @RequestBody RefreshTokenRequest request) {
    RefreshToken.parse(request.refreshToken()).ifPresent(sessions::logout);
  }

  /** Ends every session of the caller, of any role (ADR-0016). */
  @PostMapping("/logout-all")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void logoutAll(@AuthenticationPrincipal Jwt caller) {
    sessions.logoutAll(Callers.id(caller));
  }

  // A token in a shared or browser cache could be replayed by the next user of that cache.
  private static ResponseEntity<TokenResponse> uncached(IssuedTokens tokens) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(TokenResponse.from(tokens));
  }
}
