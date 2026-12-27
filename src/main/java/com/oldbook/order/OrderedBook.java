package com.oldbook.order;

import java.util.List;

import com.oldbook.catalog.BookCondition;
import jakarta.validation.constraints.NotNull;

/** A book in an order, as customers see it. */
record OrderedBook(@NotNull String title, @NotNull BookCondition condition, @NotNull Integer price,
		@NotNull Integer quantity) {

	static List<OrderedBook> listOf(Order order) {
		return order.getItems().stream()
				.map(item -> new OrderedBook(item.title(), item.condition(), item.price(), item.quantity()))
				.toList();
	}
}
