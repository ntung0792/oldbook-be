package com.oldbook.catalog;

import java.util.List;
import java.util.function.Function;

import org.springframework.data.domain.Page;

/** What the API returns. */
public final class BookViews {

	private BookViews() {
	}

	public record CategoryView(Long id, String name, String slug) {

		static CategoryView of(Category category) {
			return category == null ? null : new CategoryView(category.getId(), category.getName(), category.getSlug());
		}
	}

	/** Enough for a card in a list or a chat answer. */
	public record BookCard(Long id, String slug, String title, String author, Long priceVnd, String cover,
			BookStatus status, String reference) {

		public static BookCard of(Book book) {
			return new BookCard(book.getId(), book.getSlug(), book.getTitle(), book.getAuthor(), book.getPriceVnd(),
					book.getCover(), book.getStatus(), book.getReference());
		}
	}

	public record BookDetail(Long id, String slug, String reference, String title, String author, Long priceVnd,
			CategoryView category, String description, String publisher, Integer publicationYear, String language,
			String isbn, String cover, BookStatus status, int version) {

		static BookDetail of(Book book) {
			return new BookDetail(book.getId(), book.getSlug(), book.getReference(), book.getTitle(), book.getAuthor(),
					book.getPriceVnd(), CategoryView.of(book.getCategory()), book.getDescription(), book.getPublisher(),
					book.getPublicationYear(), book.getLanguage(), book.getIsbn(), book.getCover(), book.getStatus(),
					book.getVersion());
		}
	}

	public record PageOf<T>(List<T> items, int page, int totalPages, long total) {

		static <S, T> PageOf<T> of(Page<S> page, Function<S, T> view) {
			return new PageOf<>(page.getContent().stream().map(view).toList(), page.getNumber() + 1,
					page.getTotalPages(), page.getTotalElements());
		}
	}
}
