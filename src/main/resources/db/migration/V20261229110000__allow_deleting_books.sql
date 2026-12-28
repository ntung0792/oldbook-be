-- The owner can delete books. Orders keep their own copy of title, condition and price, and the number of the deleted
-- book, which is never used again. No order changes.
ALTER TABLE order_item DROP CONSTRAINT order_item_book_id_fkey;
