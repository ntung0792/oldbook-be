-- An account needs a phone number with a password, or a Google account. It can have both.
ALTER TABLE customer
    ALTER COLUMN phone DROP NOT NULL,
    ALTER COLUMN password_hash DROP NOT NULL,
    ADD CHECK ((phone IS NULL) = (password_hash IS NULL)),
    ADD CHECK (temporary_until IS NULL OR password_hash IS NOT NULL);

CREATE TABLE external_identity (
    provider    text        NOT NULL CHECK (provider = 'GOOGLE'),
    -- Google's permanent number of the person. The only value that finds an account.
    subject     text        NOT NULL,
    customer_id bigint      NOT NULL REFERENCES customer (id) ON DELETE CASCADE,
    -- Only shown, and used by the owner's search. It can change and can move to another person.
    email       text,
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (provider, subject),
    UNIQUE (customer_id, provider)
);
