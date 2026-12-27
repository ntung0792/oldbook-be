-- An empty delivery fee means that it has not been set yet, which keeps checkout closed.
ALTER TABLE store_setting
    ADD COLUMN name                text NOT NULL DEFAULT 'Tiệm Sách Cũ',
    ADD COLUMN phone               text,
    ADD COLUMN email               text,
    ADD COLUMN delivery_fee        integer CHECK (delivery_fee >= 0),
    ADD COLUMN bank_name           text,
    ADD COLUMN bank_account_number text,
    ADD COLUMN bank_account_holder text;
