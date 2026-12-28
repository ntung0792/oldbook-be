-- The customer also gets an email when the order is completed.
ALTER TABLE order_email
    DROP CONSTRAINT order_email_kind_check,
    ADD CONSTRAINT order_email_kind_check
        CHECK (kind IN ('PLACED', 'CONFIRMED', 'SHIPPED', 'COMPLETED', 'CANCELLED', 'NEW_ORDER'));
