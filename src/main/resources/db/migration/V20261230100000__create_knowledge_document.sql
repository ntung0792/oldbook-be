-- Needs the database image with pgvector.
CREATE EXTENSION vector;

-- The texts that the chatbot searches: one for each book, and one for each topic of the policies. Prices and stock are
-- never here, because they are read from the books.
CREATE TABLE knowledge_document (
    id              bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    kind            text        NOT NULL CHECK (kind IN ('BOOK', 'POLICY')),
    book_id         bigint      REFERENCES book (id) ON DELETE CASCADE,
    -- Long texts have several parts.
    part            smallint    NOT NULL,
    content         text        NOT NULL,
    -- The same text without accents. Title, author and heading count more.
    words           tsvector    NOT NULL,
    content_hash    text        NOT NULL,
    -- Whether the vector of this text is still missing, there, or could not be made.
    status          text        NOT NULL DEFAULT 'WAITING' CHECK (status IN ('WAITING', 'READY', 'FAILED')),
    attempts        integer     NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    embedding       vector(1024),
    -- The model that made the vector. Vectors of different models cannot be compared.
    embedding_model text,
    CHECK ((kind = 'BOOK') = (book_id IS NOT NULL)),
    CHECK ((status = 'READY') = (embedding IS NOT NULL)),
    CHECK ((embedding IS NULL) = (embedding_model IS NULL)),
    -- Begins with the book, so deleting a book finds its texts quickly.
    UNIQUE NULLS NOT DISTINCT (book_id, kind, part)
);
