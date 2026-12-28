-- A customer who forgot the password asked for a link by email. A new request replaces the one before.
CREATE TABLE password_reset (
    customer_id     bigint      PRIMARY KEY REFERENCES customer (id) ON DELETE CASCADE,
    -- Unique, so an email that is being sent notices a newer request.
    request         uuid        NOT NULL DEFAULT gen_random_uuid(),
    created_at      timestamptz NOT NULL DEFAULT now(),
    attempts        integer     NOT NULL DEFAULT 0,
    -- When to send the email. Missing after it was sent.
    next_attempt_at timestamptz DEFAULT now(),
    -- The secret is only in the email. Missing until it is written, or when the account has no password.
    token_hash      text        UNIQUE,
    valid_until     timestamptz,
    CHECK ((token_hash IS NULL) = (valid_until IS NULL))
);
