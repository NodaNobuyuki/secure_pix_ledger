# ADR-0016: Rotate opaque refresh tokens, detect reuse, and log out by revoking sessions

- **Status:** Accepted
- **Date:** 2026-12-14

## Context

An access token lasts 10 minutes and cannot be revoked
([ADR-0014](0014-jwt-access-tokens.md)), so today a client must send the password again every
10 minutes, and a user has no way to end a session. The brief asks for refresh tokens with
rotation, and the roadmap promises reuse detection.

A refresh token is worth more to a thief than an access token: it lasts longer, and each use
yields fresh access tokens. The known ways it leaks are logs, a compromised device, and a client
that stores it carelessly. Two properties limit the damage:

- **Rotation:** each refresh token works once. Using it returns a new one.
- **Reuse detection:** if a used token comes back, either the thief or the real client is
  holding a stale copy. The server cannot tell which, so it ends the whole session
  (OAuth 2.0 Security BCP, RFC 9700 section 4.14).

Three facts from the existing design shape this one:

- ADR-0014 already chose opaque refresh tokens stored in the database, sent in the JSON body (no
  cookies, so CSRF protection stays off).
- The application's database role cannot `UPDATE` anything except two `accounts` columns
  ([ADR-0012](0012-least-privilege-database-role.md)). Marking a token used or a session revoked
  needs new, equally narrow grants.
- The access token's `amr` claim records how the user logged in, and MFA
  (ADR-0018, not written yet) will rely on it. A refresh must carry the
  original login's `amr` forward, or refreshing becomes a way around MFA.

## Decision

- **Sessions and tokens.** Each successful login starts a **session**: a chain of refresh
  tokens. Each refresh token belongs to exactly one session.
- **Token format:** `spl_rt_` followed by 32 bytes from `SecureRandom`, base64url without
  padding (43 characters). The prefix lets secret scanners and log filters spot a leaked token.
- **Only hashes are stored.** The database keeps the token's SHA-256 (hex). A token carries
  256 bits of randomness, so a fast hash is enough; Argon2 protects guessable secrets, and these
  are not guessable. Lookups go by hash, so the plaintext never reaches the database or its logs.
- **Lifetimes,** configurable (`app.auth.refresh.idle-timeout`, `app.auth.refresh.max-lifetime`):

  | Limit | Default | Meaning |
  |---|---|---|
  | Idle timeout | **30 minutes** | Each refresh token expires 30 minutes after it is issued |
  | Absolute lifetime | **12 hours** | A session ends 12 hours after login, however active it is; then log in again |

  A new token's expiry is the earlier of the two, so `refreshExpiresIn` never promises more than
  the session has left. Time comes from the application's `Clock`, as in ADR-0014.
- **Endpoints:**

  | Endpoint | Auth | Body | Success |
  |---|---|---|---|
  | `POST /auth/login` | public | `{username, password}` | `200`, now also with `refreshToken` and `refreshExpiresIn` |
  | `POST /auth/refresh` | public | `{refreshToken}` | `200`, same shape as login |
  | `POST /auth/logout` | public | `{refreshToken}` | `204` |
  | `POST /auth/logout-all` | access token (any role) | none | `204` |

  Login and refresh answer `{accessToken, tokenType: "Bearer", expiresIn, refreshToken,
  refreshExpiresIn}` with `Cache-Control: no-store`. Like login, the public endpoints ignore any
  bearer token sent to them.
- **Refresh, in one transaction:**
  1. A token that does not match the format is refused before any database work.
  2. Mark the presented token used with a conditional update (`SET used_at = now WHERE
     token_hash = ? AND used_at IS NULL`). Exactly one of two concurrent requests with the same
     token can win it.
  3. If the update touched no row and the token exists, it was **already used: reuse**. Revoke
     its session (reason `REUSE`), log a `WARN` with the user id and session id (never the
     token), and refuse. The revocation **commits even though the request fails**; a rollback
     here would silently undo the defense. The `WARN` is logged only when this call ends the
     session: a client that retries a used token after logging out is not a theft signal.
  4. Refuse if the token or its session has expired, or the session is revoked.
  5. Issue a new refresh token in the same session, and an access token for the session's user
     with the session's `amr` and the user's current role.
- **One answer for every refresh failure:** `401` with problem type `invalid-refresh-token`,
  whether the token is malformed, unknown, expired, reused or from a revoked session. The client
  only needs to know "log in again"; telling the cases apart would help an attacker probe stolen
  tokens. Malformed JSON stays a `400`, as for every endpoint
  ([ADR-0011](0011-http-error-contract.md)).
- **Strict reuse, no grace period.** Any second use of a token revokes its session, even a
  retry a second later. A client that loses a refresh response (a timeout, a dropped connection)
  is logged out and must log in again.
- **Logout:**
  - `POST /auth/logout` revokes the session of the token it is given (reason `LOGOUT`). Holding
    any token of the session is the proof: whoever has it could use it anyway. It answers `204`
    whatever happened (unknown, malformed or already revoked token), so it is not an oracle for
    token validity, and it works even after the access token has expired.
  - `POST /auth/logout-all` revokes every active session of the caller (reason `LOGOUT_ALL`), for
    a lost or shared device.
  - **Access tokens already issued stay valid until they expire,** up to 10 minutes, as
    ADR-0014 accepted. Logout stops new ones from being issued.
- **Storage** (next migration, `V6`):
  - `refresh_sessions`: id, user (foreign key), `amr`, created at, expires at (absolute),
    revoked at, revoke reason (`LOGOUT`, `LOGOUT_ALL`, `REUSE`).
  - `refresh_tokens`: token hash (primary key), session (foreign key), issued at, expires at,
    used at.
  - **Grants:** `SELECT, INSERT` on both, plus `UPDATE (revoked_at, revoke_reason)` on
    `refresh_sessions` and `UPDATE (used_at)` on `refresh_tokens`. No `DELETE`.
  - **One-way columns:** a trigger lets `used_at` and `revoked_at` go only from `NULL` to a
    value, never back, so even SQL injection as the application role cannot revive a used token
    or a revoked session.

## Alternatives considered

- **JWT refresh tokens:** they verify without a lookup, but rotation and reuse detection need a
  record of which tokens were used, so the lookup comes back anyway, and a signed token still
  cannot be revoked.
- **A grace period for concurrent refreshes:** it spares clients that retry, but either the
  grace period re-issues tokens (so a thief racing within it wins too, and the server must keep
  the successor's plaintext to hand it out again) or it only skips the revocation (and the
  retrying client is stuck with a dead token anyway). Not worth the complexity here.
- **Plaintext tokens in the database:** anyone who can read the table, including a backup,
  could use every live session.
- **Argon2 or an HMAC with a server-side secret instead of SHA-256:** Argon2 adds cost to
  every refresh for no gain on random tokens. A secret key (a pepper) would protect against a
  database dump, but SHA-256 of 256 random bits already cannot be reversed.
- **One table with a `family_id` column:** possible, but revocation would mean updating every
  token row of the family, and the session's absolute expiry and `amr` would repeat on each row.
- **`400 invalid_grant`, as an OAuth token endpoint answers (RFC 6749 section 5.2):** we are
  not an OAuth authorization server (ADR-0014), and our login already answers `401`.
- **Logout that requires the access token:** a client whose access token has expired would have
  to refresh just to log out, and it would prove nothing the refresh token does not.
- **A deny list of access token ids (`jti`) checked on every request:** it would make logout
  immediate, but it brings back a database or cache lookup on every call, which JWTs avoid.
  Revisit if 10 minutes becomes too long.

## Consequences

- Clients stay logged in for up to 12 hours without resending the password, and users can end
  one session or all of them.
- A stolen refresh token works only until the real client refreshes; then the session dies for
  both, and the `WARN` log shows it happened.
- **The login response changes:** API tests and the README demo learn the new fields.
- Clients must store the newest refresh token after every refresh and must not retry a refresh
  blindly. A lost response costs a login.
- Every refresh writes two rows, and nothing deletes expired ones yet. A cleanup job needs its
  own `DELETE` grant and decision; until then the tables only grow (slowly, with synthetic data).
- The refresh and logout endpoints are public and cost no hashing work, but they still need the
  rate limiting of ADR-0017.
- MFA (ADR-0018) only has to set the session's `amr` at login; refresh copies it.
- Revisit the 30-minute and 12-hour defaults if a real client appears, and the deny list if
  logout needs to be immediate.
