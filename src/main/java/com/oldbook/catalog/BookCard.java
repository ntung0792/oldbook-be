package com.oldbook.catalog;

import jakarta.validation.constraints.NotNull;

/** A book in a list. */
public record BookCard(@NotNull Long id, @NotNull String title, @NotNull String author,
		@NotNull BookCondition condition, @NotNull Integer price, @NotNull String coverUrl) {
}
