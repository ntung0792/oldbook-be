-- There is only one kind of store now. The column "mode" stays for one more release, so the previous version can
-- still start after a rollback. Nothing reads it any more.
INSERT INTO store_setting (id, mode) VALUES (1, 'REAL') ON CONFLICT (id) DO NOTHING;
