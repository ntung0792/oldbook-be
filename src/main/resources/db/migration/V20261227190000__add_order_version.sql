-- Goes up with every change, so the owner never overwrites a change they have not seen.
ALTER TABLE orders ADD COLUMN version integer NOT NULL DEFAULT 0;
