package com.oldbook.catalog;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.oldbook.catalog.BookViews.BookCard;
import com.oldbook.catalog.BookViews.BookDetail;
import com.oldbook.catalog.BookViews.PageOf;
import com.oldbook.common.ApiException;
import com.oldbook.common.VietnameseText;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Finds books by title, author or ISBN, ignoring case and accents. Every word must match. */
@Service
@Transactional(readOnly = true)
public class BookSearch {

	private static final int PAGE_SIZE = 24;
	private static final Pattern REFERENCE = Pattern.compile("(?i)\\s*OB-?(\\d{1,15})\\s*");
	private static final Pattern ISBN = Pattern.compile("\\s*\\d[\\d\\s-]{8,16}[\\dxX]\\s*");

	private final BookRepository books;

	BookSearch(BookRepository books) {
		this.books = books;
	}

	public PageOf<BookCard> available(String query, String categorySlug, String sort, int page) {
		Specification<Book> filter = status(BookStatus.AVAILABLE).and(matches(query));
		if (categorySlug != null && !categorySlug.isBlank()) {
			filter = filter.and((book, q, cb) -> cb.equal(book.get("category").get("slug"), categorySlug));
		}
		Sort newest = Sort.by(Sort.Direction.DESC, "listedAt", "id");
		Sort order = switch (sort == null ? "" : sort) {
			case "price-asc" -> Sort.by("priceVnd").and(newest);
			case "price-desc" -> Sort.by(Sort.Direction.DESC, "priceVnd").and(newest);
			default -> newest;
		};
		return PageOf.of(books.findAll(filter, pageRequest(page, order)), BookCard::of);
	}

	/** Available and sold books are public. A draft looks as if it does not exist. */
	public BookDetail publicBook(long id) {
		return books.findById(id).filter(book -> book.getStatus() != BookStatus.DRAFT).map(BookDetail::of)
				.orElseThrow(() -> ApiException.notFound("Không tìm thấy cuốn sách này."));
	}

	public PageOf<BookCard> all(String query, BookStatus status, int page) {
		Matcher reference = REFERENCE.matcher(query == null ? "" : query);
		Specification<Book> filter = reference.matches()
				? (book, q, cb) -> cb.equal(book.get("id"), Long.valueOf(reference.group(1)))
				: matches(query);
		if (status != null) {
			filter = filter.and(status(status));
		}
		return PageOf.of(books.findAll(filter, pageRequest(page, Sort.by(Sort.Direction.DESC, "updatedAt", "id"))),
				BookCard::of);
	}

	private static PageRequest pageRequest(int page, Sort order) {
		return PageRequest.of(Math.clamp(page, 1, 100_000) - 1, PAGE_SIZE, order);
	}

	private static Specification<Book> status(BookStatus status) {
		return (book, q, cb) -> cb.equal(book.get("status"), status);
	}

	private static Specification<Book> matches(String query) {
		return (book, q, cb) -> {
			if (query == null || query.isBlank()) {
				return cb.conjunction();
			}
			List<Predicate> all = new ArrayList<>();
			for (String word : words(query)) {
				all.add(cb.like(book.get("searchText"), "%" + word + "%"));
			}
			// Only punctuation was typed: nothing can match.
			return all.isEmpty() ? cb.disjunction() : cb.and(all.toArray(Predicate[]::new));
		};
	}

	/** Letters and digits only, so no word can contain a wildcard. */
	public static List<String> words(String query) {
		String plain = ISBN.matcher(query).matches()
				? query.replaceAll("[\\s-]", "").toLowerCase()
				: VietnameseText.plain(query);
		return plain.isEmpty() ? List.of() : List.of(plain.split(" ")).stream().distinct().limit(12).toList();
	}
}
