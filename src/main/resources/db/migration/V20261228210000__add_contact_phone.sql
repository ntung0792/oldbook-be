-- For accounts created with Google, which have no phone number to sign in with. Nobody checked that this number belongs
-- to the customer, so it is only for delivery and contact, and several accounts can have the same one.
ALTER TABLE customer
    ADD COLUMN contact_phone text,
    ADD CHECK (contact_phone IS NULL OR phone IS NULL);
