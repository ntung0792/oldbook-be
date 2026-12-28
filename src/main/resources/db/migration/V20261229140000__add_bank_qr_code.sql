-- A small PNG picture as text, "data:image/png;base64,...". In the database and not between the photos, because
-- everybody can open the photos, but only customers who pay by bank transfer may see the account.
ALTER TABLE store_setting ADD COLUMN bank_qr_code text;
