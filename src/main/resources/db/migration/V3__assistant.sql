-- What the chatbot knows about a book. A row needs work when the two hashes differ.
ALTER TABLE book
    ADD COLUMN content_hash    varchar(64) NOT NULL DEFAULT '',
    ADD COLUMN embedding       vector(1536),
    ADD COLUMN embedded_hash   varchar(64),
    ADD COLUMN embedded_model  varchar(100),
    ADD COLUMN embed_attempts  integer NOT NULL DEFAULT 0,
    ADD COLUMN embed_after     timestamptz;
ALTER TABLE book ALTER COLUMN content_hash DROP DEFAULT;

-- Money already spent or possibly spent at OpenAI, per UTC month.
CREATE TABLE ai_budget (
    month     date PRIMARY KEY,
    spent_usd numeric(14, 9) NOT NULL
);

-- Daily totals only. Never message text, addresses or sessions.
CREATE TABLE ai_usage (
    day           date PRIMARY KEY,
    questions     bigint         NOT NULL DEFAULT 0,
    calls         bigint         NOT NULL DEFAULT 0,
    input_tokens  bigint         NOT NULL DEFAULT 0,
    output_tokens bigint         NOT NULL DEFAULT 0,
    cost_usd      numeric(14, 9) NOT NULL DEFAULT 0
);
