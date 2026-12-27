CREATE TABLE customer (
    -- Never used again after a customer is deleted, because sessions refer to it.
    id              bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    phone           text        NOT NULL UNIQUE,
    password_hash   text        NOT NULL,
    -- Set while the password is a temporary one from the owner.
    temporary_until timestamptz,
    name            text        NOT NULL,
    -- The default delivery address, complete or missing.
    province        text,
    ward            text,
    street          text,
    created_at      timestamptz NOT NULL DEFAULT now(),
    CHECK (num_nonnulls(province, ward, street) IN (0, 3))
);

-- Empty for guests. All earlier orders stay guest orders, and so do the orders of a deleted customer.
ALTER TABLE orders ADD COLUMN customer_id bigint REFERENCES customer (id) ON DELETE SET NULL;

CREATE INDEX orders_by_customer ON orders (customer_id, created_at);
