package com.oldbook.catalog;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The book form.
 *
 * @param photoIds uploaded photos in the order to show them. The first is the cover.
 * @param loadedQuantity the quantity that the form showed when it was opened. Required when changing a book.
 */
record BookInput(
		@NotBlank @Size(max = 200) String title,
		@NotBlank @Size(max = 200) String author,
		@NotNull Long categoryId,
		@NotNull BookCondition condition,
		@Size(max = 1000) String conditionNotes,
		@NotNull @Min(1_000) @Max(100_000_000) Integer price,
		@NotNull @Min(0) @Max(999) Integer quantity,
		Integer loadedQuantity,
		@NotNull Boolean visible,
		@NotEmpty @Size(max = 6) List<@NotNull UUID> photoIds,
		@Size(max = 200) String publisher,
		@Min(1000) @Max(2100) Integer publishedYear,
		@Size(max = 5000) String description) {
}
