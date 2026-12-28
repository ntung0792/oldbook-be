-- Shown to the customer. Empty for orders that are not cancelled, and for those cancelled before it was required.
ALTER TABLE orders ADD COLUMN cancel_reason text;
