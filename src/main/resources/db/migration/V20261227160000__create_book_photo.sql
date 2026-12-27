-- A photo is uploaded first and attached to a book when the book is saved. Unattached photos are deleted after a day.
CREATE TABLE book_photo (
    id         uuid        PRIMARY KEY,
    book_id    bigint,
    position   smallint,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX book_photo_unattached ON book_photo (created_at) WHERE book_id IS NULL;
