-- One person signed in with one browser.
CREATE TABLE login (
    id          bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- Empty for the owner.
    customer_id bigint      REFERENCES customer (id) ON DELETE CASCADE,
    created_at  timestamptz NOT NULL DEFAULT now(),
    expires_at  timestamptz NOT NULL,
    -- Set when the login ends before it expires.
    ended_at    timestamptz
);

CREATE INDEX login_customer ON login (customer_id);
CREATE INDEX login_ended ON login (ended_at);

CREATE TABLE refresh_token (
    -- The token itself is only in the browser.
    token_hash text        PRIMARY KEY,
    login_id   bigint      NOT NULL REFERENCES login (id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now(),
    -- Set when the token was replaced by a new one.
    used_at    timestamptz
);

CREATE INDEX refresh_token_login ON refresh_token (login_id);

-- Sessions are no longer used, so everybody signs in again once. The empty tables stay for now, because the previous
-- version of the server needs them after a rollback.
DELETE FROM spring_session;
