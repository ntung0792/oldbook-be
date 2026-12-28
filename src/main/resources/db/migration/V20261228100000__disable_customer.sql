-- Set while the owner has disabled the account.
ALTER TABLE customer ADD COLUMN disabled_at timestamptz;
