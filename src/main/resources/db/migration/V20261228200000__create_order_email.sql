-- One row for each email about an order. It is saved together with the order, and sent afterwards. It holds no address
-- and no text, because both come from the order when the email is sent.
CREATE TABLE order_email (
    id              bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id        bigint      NOT NULL REFERENCES orders (id),
    -- NEW_ORDER goes to the owner, all others to the customer.
    kind            text        NOT NULL CHECK (kind IN ('PLACED', 'CONFIRMED', 'SHIPPED', 'CANCELLED', 'NEW_ORDER')),
    status          text        NOT NULL DEFAULT 'WAITING' CHECK (status IN ('WAITING', 'SENDING', 'SENT', 'FAILED')),
    attempts        integer     NOT NULL DEFAULT 0,
    created_at      timestamptz NOT NULL DEFAULT now(),
    -- While the status is SENDING: when to try again if the server stopped in the middle.
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    sent_at         timestamptz,
    CHECK ((status = 'SENT') = (sent_at IS NOT NULL))
);

CREATE INDEX order_email_order ON order_email (order_id);
CREATE INDEX order_email_unfinished ON order_email (next_attempt_at) WHERE status IN ('WAITING', 'SENDING');
