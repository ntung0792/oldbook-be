package com.oldbook.catalog;

import java.util.List;
import java.util.UUID;

import com.oldbook.catalog.OwnerBookService.BookWithPhotos;
import com.oldbook.common.ApiException;
import com.oldbook.photo.Photo;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/books")
class OwnerBookController {

	record OwnerBookList(@NotNull List<OwnerBookRow> books, @NotNull Long total, @NotNull Integer pages) {
	}

	record OwnerBookRow(@NotNull Long id, @NotNull String title, @NotNull String author,
			@NotNull BookCondition condition, @NotNull Integer price, @NotNull Integer quantity,
			@NotNull Boolean visible, @NotNull String coverUrl) {
	}

	record OwnerBook(@NotNull Long id, @NotNull String title, @NotNull String author, @NotNull Long categoryId,
			@NotNull BookCondition condition, String conditionNotes, @NotNull Integer price, @NotNull Integer quantity,
			@NotNull Boolean visible, @NotNull List<OwnerPhoto> photos, String publisher, Integer publishedYear,
			String description) {
	}

	record OwnerPhoto(@NotNull UUID id, @NotNull String smallUrl) {
	}

	record NewBook(@NotNull Long id) {
	}

	record Visibility(@NotNull Boolean visible) {
	}

	/**
	 * Either the chosen books, or all books that a search finds.
	 *
	 * @param allFound the search text. An empty one finds every book.
	 */
	record BookDeletion(@Size(min = 1, max = 100) List<@NotNull Long> ids, @Size(max = 200) String allFound) {
	}

	private final OwnerBookService books;

	OwnerBookController(OwnerBookService books) {
		this.books = books;
	}

	@GetMapping
	OwnerBookList list(@RequestParam(defaultValue = "") @Size(max = 200) String q,
			@RequestParam(defaultValue = "1") @Min(1) @Max(100_000) int page) {
		Page<BookWithPhotos> found = books.search(q, page);
		return new OwnerBookList(found.map(OwnerBookController::row).toList(), found.getTotalElements(),
				found.getTotalPages());
	}

	@GetMapping("/{id}")
	OwnerBook get(@PathVariable long id) {
		BookWithPhotos found = books.get(id);
		Book book = found.book();
		return new OwnerBook(book.getId(), book.getTitle(), book.getAuthor(), book.getCategory().getId(),
				book.getCondition(), book.getConditionNotes(), book.getPrice(), book.getQuantity(), book.isVisible(),
				found.photos().stream().map(photo -> new OwnerPhoto(photo.id(), photo.smallUrl())).toList(),
				book.getPublisher(), book.getPublishedYear(), book.getDescription());
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	NewBook add(@Valid @RequestBody BookInput input) {
		return new NewBook(books.add(input));
	}

	@PutMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void change(@PathVariable long id, @Valid @RequestBody BookInput input) {
		books.change(id, input);
	}

	@PutMapping("/{id}/visibility")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void setVisible(@PathVariable long id, @Valid @RequestBody Visibility input) {
		books.setVisible(id, input.visible());
	}

	/** Deleted books cannot be restored. Orders that contain them do not change. */
	@PostMapping("/deletion")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@Valid @RequestBody BookDeletion input) {
		if ((input.ids() == null) == (input.allFound() == null)) {
			throw ApiException.invalid("ids", input.ids() == null ? "REQUIRED" : "INVALID");
		}
		if (input.ids() != null) {
			books.delete(input.ids());
		}
		else {
			books.deleteFound(input.allFound());
		}
	}

	private static OwnerBookRow row(BookWithPhotos found) {
		Book book = found.book();
		Photo cover = found.photos().getFirst();
		return new OwnerBookRow(book.getId(), book.getTitle(), book.getAuthor(), book.getCondition(), book.getPrice(),
				book.getQuantity(), book.isVisible(), cover.smallUrl());
	}
}
