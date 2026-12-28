package com.oldbook.catalog;

import java.util.List;

import com.oldbook.catalog.CatalogueService.Filter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What customers see. Hidden books never appear here. */
@RestController
@RequestMapping("/api")
class CatalogueController {

	record BookList(@NotNull List<BookCard> books, @NotNull Long total, @NotNull Integer pages) {
	}

	record BookCard(@NotNull Long id, @NotNull String title, @NotNull String author, @NotNull BookCondition condition,
			@NotNull Integer price, @NotNull String coverUrl) {
	}

	/** A quantity of 0 means that the book is sold. */
	record BookPage(@NotNull Long id, @NotNull String title, @NotNull String author, @NotNull String category,
			@NotNull BookCondition condition, String conditionNotes, @NotNull Integer price, @NotNull Integer quantity,
			@NotNull List<BookPhoto> photos, String publisher, Integer publishedYear, String description) {
	}

	record BookPhoto(@NotNull String smallUrl, @NotNull String largeUrl) {
	}

	record CartInput(@NotNull @Size(max = 100) List<@NotNull @Valid CartItemInput> items) {
	}

	record CartItemInput(@NotNull Long bookId, @NotNull @Min(1) @Max(999) Integer quantity) {
	}

	/**
	 * The current state of a cart.
	 *
	 * @param subtotal the price of the copies that can be bought now
	 * @param deliveryFee missing while checkout is closed
	 */
	record Cart(@NotNull List<CartItem> items, @NotNull Long subtotal, Integer deliveryFee,
			@NotNull Boolean checkoutOpen, @NotNull Integer maxCopies, @NotNull Boolean tooManyCopies) {
	}

	/**
	 * @param available the copies that can be bought now. With 0, the book must be removed from the cart.
	 * @param book missing when the book is hidden
	 */
	record CartItem(@NotNull Long bookId, @NotNull Integer available, BookCard book) {
	}

	private final CatalogueService catalogue;

	CatalogueController(CatalogueService catalogue) {
		this.catalogue = catalogue;
	}

	@GetMapping("/categories")
	List<CategoryWithCount> categories() {
		return catalogue.categories();
	}

	@GetMapping("/books")
	BookList books(@RequestParam(defaultValue = "") @Size(max = 200) String q,
			@RequestParam(defaultValue = "") List<Long> category,
			@RequestParam(defaultValue = "") List<BookCondition> condition,
			@RequestParam(defaultValue = "0") int minPrice,
			@RequestParam(defaultValue = "" + Integer.MAX_VALUE) int maxPrice,
			@RequestParam(defaultValue = "NEWEST") BookSort sort,
			@RequestParam(defaultValue = "1") @Min(1) @Max(100_000) int page) {
		return catalogue.search(new Filter(q, category, condition, minPrice, maxPrice), sort, page);
	}

	@GetMapping("/books/{id}")
	BookPage book(@PathVariable long id) {
		return catalogue.book(id);
	}

	@PostMapping("/cart/check")
	Cart checkCart(@Valid @RequestBody CartInput input) {
		return catalogue.checkCart(input.items());
	}
}
