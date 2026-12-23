-- Login sessions and their refresh tokens (ADR-0016). All times come from the application's clock,
-- so there are no now() defaults to mix with it.

CREATE TABLE refresh_sessions (
    id            UUID        NOT NULL,
    user_id       UUID        NOT NULL,
    -- How the user logged in. Refreshing copies it into each new access token's amr claim, so a
    -- refresh can never claim a stronger login than the one that happened.
    amr           VARCHAR(16) NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL,
    -- Absolute: the session ends here however often it is refreshed.
    expires_at    TIMESTAMPTZ NOT NULL,
    revoked_at    TIMESTAMPTZ,
    revoke_reason VARCHAR(16),
    CONSTRAINT refresh_sessions_pk PRIMARY KEY (id),
    CONSTRAINT refresh_sessions_user_fk FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT refresh_sessions_amr_valid CHECK (amr IN ('PASSWORD')),
    CONSTRAINT refresh_sessions_expires_after_creation CHECK (expires_at > created_at),
    CONSTRAINT refresh_sessions_revoke_reason_valid
        CHECK (revoke_reason IN ('LOGOUT', 'LOGOUT_ALL', 'REUSE')),
    CONSTRAINT refresh_sessions_revoke_reason_iff_revoked
        CHECK ((revoked_at IS NULL) = (revoke_reason IS NULL))
);

-- Logging out everywhere looks up a user's live sessions; revoked ones only pile up.
CREATE INDEX refresh_sessions_user_live_idx ON refresh_sessions (user_id) WHERE revoked_at IS NULL;

-- No index on session_id: tokens are only ever looked up by hash.
CREATE TABLE refresh_tokens (
    -- Hex SHA-256 of the token. The token itself is never stored; the check catches a bug that
    -- would try to.
    token_hash CHAR(64)    NOT NULL,
    session_id UUID        NOT NULL,
    issued_at  TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    used_at    TIMESTAMPTZ,
    CONSTRAINT refresh_tokens_pk PRIMARY KEY (token_hash),
    CONSTRAINT refresh_tokens_session_fk FOREIGN KEY (session_id) REFERENCES refresh_sessions (id),
    CONSTRAINT refresh_tokens_token_hash_hex CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT refresh_tokens_expires_after_issue CHECK (expires_at > issued_at)
);

-- Using a token and revoking a session are final. The application role may write these columns (it
-- has to), so the grants below cannot stop it from clearing them again; these triggers do.
CREATE FUNCTION reject_refresh_token_unuse() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF OLD.used_at IS NOT NULL AND NEW.used_at IS DISTINCT FROM OLD.used_at THEN
        RAISE EXCEPTION 'refresh_tokens_use_is_final: a used refresh token stays used'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'refresh_tokens_use_is_final';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER refresh_tokens_use_is_final
    BEFORE UPDATE ON refresh_tokens
    FOR EACH ROW EXECUTE FUNCTION reject_refresh_token_unuse();

CREATE FUNCTION reject_refresh_session_revival() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF OLD.revoked_at IS NOT NULL
       AND (NEW.revoked_at, NEW.revoke_reason)
           IS DISTINCT FROM (OLD.revoked_at, OLD.revoke_reason) THEN
        RAISE EXCEPTION 'refresh_sessions_revocation_is_final: a revoked session stays revoked'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'refresh_sessions_revocation_is_final';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER refresh_sessions_revocation_is_final
    BEFORE UPDATE ON refresh_sessions
    FOR EACH ROW EXECUTE FUNCTION reject_refresh_session_revival();

-- Column-level, like V2: the application can spend a token and end a session, but not prolong
-- either, hand one to another user, or delete the evidence (ADR-0012).
GRANT SELECT, INSERT ON refresh_sessions, refresh_tokens TO "${app_role}";
GRANT UPDATE (revoked_at, revoke_reason) ON refresh_sessions TO "${app_role}";
GRANT UPDATE (used_at) ON refresh_tokens TO "${app_role}";
