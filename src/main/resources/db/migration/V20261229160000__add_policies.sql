-- The rules of the store in the owner's words, such as returns. Empty means that nothing is published.
ALTER TABLE store_setting ADD COLUMN policies text;
