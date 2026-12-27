package com.oldbook.order;

import com.oldbook.catalog.Book;
import com.oldbook.catalog.BookCondition;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

/** A book in an order, with its details as they were when the order was placed. */
@Embeddable
record OrderItem(long bookId, String title, @Enumerated(EnumType.STRING) BookCondition condition, int price,
		int quantity) {

	static OrderItem of(Book book, int quantity) {
		return new OrderItem(book.getId(), book.getTitle(), book.getCondition(), book.getPrice(), quantity);
	}
}
