-- Since when a text has no vector. Failed attempts do not change it.
ALTER TABLE knowledge_document ADD COLUMN waiting_since timestamptz NOT NULL DEFAULT now();

CREATE INDEX knowledge_document_waiting ON knowledge_document (next_attempt_at) WHERE status = 'WAITING';
