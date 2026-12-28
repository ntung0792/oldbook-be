ALTER TABLE orders
    -- Empty when the customer entered none.
    ADD COLUMN email text,
    -- Entered by the owner when shipping. Orders shipped before this version have none.
    ADD COLUMN shipping_code text,
    ADD COLUMN carrier text,
    ADD CHECK (carrier IS NULL OR shipping_code IS NOT NULL);

-- Unused since the version before this one.
ALTER TABLE store_setting DROP COLUMN mode;
