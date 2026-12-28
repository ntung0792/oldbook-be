-- The address that the customer verified with a link by email, or that Google verified. The address of the account counts
-- as verified while it is the same. So an older server that changes the address cannot make a wrong one count.
-- Existing addresses are kept, but nobody verified them yet.
ALTER TABLE customer ADD COLUMN verified_email text;

-- An address that waits until the customer verifies it. Several accounts can try the same address, but only one gets it.
CREATE TABLE email_verification (
    customer_id     bigint      PRIMARY KEY REFERENCES customer (id) ON DELETE CASCADE,
    address         text        NOT NULL,
    -- Unique, so an email that is being sent notices a newer request.
    request         uuid        NOT NULL DEFAULT gen_random_uuid(),
    created_at      timestamptz NOT NULL DEFAULT now(),
    attempts        integer     NOT NULL DEFAULT 0,
    -- When to send the email. Missing after it was sent.
    next_attempt_at timestamptz DEFAULT now(),
    -- The secret is only in the email. Missing until it is written, or when the address belongs to another account.
    token_hash      text        UNIQUE,
    valid_until     timestamptz,
    CHECK ((token_hash IS NULL) = (valid_until IS NULL))
);
