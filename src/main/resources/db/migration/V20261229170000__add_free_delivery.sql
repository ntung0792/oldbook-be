-- Delivery costs nothing when the books of an order cost at least this much. Empty means that there is no such offer.
ALTER TABLE store_setting ADD COLUMN free_delivery_from integer DEFAULT 500000 CHECK (free_delivery_from > 0);

-- The amount that made the delivery of this order free. Empty when it was not the reason.
ALTER TABLE orders ADD COLUMN free_delivery_from integer;
