-- Other names that open an account, together with its password. Nobody checked that the email address belongs to the
-- customer. It is always in small letters.
ALTER TABLE customer
    ADD COLUMN account_email text UNIQUE,
    ADD COLUMN nickname      text;

CREATE UNIQUE INDEX customer_nickname_key ON customer (lower(nickname));

-- Customers with a password and a Google account can sign in with Google's address too, unless two of them share it.
UPDATE customer SET account_email = lower(identity.email)
FROM external_identity identity
WHERE identity.customer_id = customer.id AND password_hash IS NOT NULL AND length(identity.email) <= 254
  AND identity.email ~ '^[A-Za-z0-9_%+''-]+(\.[A-Za-z0-9_%+''-]+)*@([A-Za-z0-9-]+\.)+[A-Za-z]{2,}$'
  AND NOT EXISTS (
      SELECT 1 FROM external_identity other JOIN customer holder ON holder.id = other.customer_id
      WHERE holder.password_hash IS NOT NULL AND holder.id <> customer.id
        AND lower(other.email) = lower(identity.email));
