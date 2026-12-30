package com.oldbook.catalog;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.oldbook.common.ApiError;
import com.oldbook.common.ApiException;
import com.oldbook.common.Text;
import com.oldbook.photo.Photo;
import com.oldbook.photo.PhotoService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What the owner can do with books. */
@Service
class OwnerBookService {

	record BookWithPhotos(Book book, List<Photo> photos) {
	}

	private static final int PAGE_SIZE = 20;

	private final BookRepository books;
	private final CategoryRepository categories;
	private final PhotoService photos;
	private final ApplicationEventPublisher events;

	OwnerBookService(BookRepository books, CategoryRepository categories, PhotoService photos,
			ApplicationEventPublisher events) {
		this.books = books;
		this.categories = categories;
		this.photos = photos;
		this.events = events;
	}

	/** All books, newest first, including hidden and sold-out ones. */
	@Transactional(readOnly = true)
	Page<BookWithPhotos> search(String text, int page) {
		Page<Book> found = books.search(Text.searchPattern(text),
				PageRequest.of(page - 1, PAGE_SIZE, Sort.by(Sort.Direction.DESC, "id")));
		Map<Long, List<Photo>> all = photos.ofBooks(found.map(Book::getId).toList());
		return found.map(book -> new BookWithPhotos(book, all.get(book.getId())));
	}

	@Transactional(readOnly = true)
	BookWithPhotos get(long id) {
		Book book = books.findById(id).orElseThrow(ApiException::notFound);
		return new BookWithPhotos(book, photos.ofBooks(List.of(id)).get(id));
	}

	@Transactional
	long add(BookInput input) {
		return save(new Book(), input);
	}

	@Transactional
	void change(long id, BookInput input) {
		if (input.loadedQuantity() == null) {
			throw ApiException.invalid("loadedQuantity", "REQUIRED");
		}
		Book book = books.findAndLock(id).orElseThrow(ApiException::notFound);
		if (book.getQuantity() != input.loadedQuantity()) {
			// An order changed the quantity while the owner was editing.
			throw new ApiException(HttpStatus.CONFLICT,
					new ApiError("QUANTITY_CHANGED", List.of(), Map.of("quantity", book.getQuantity())));
		}
		save(book, input);
	}

	@Transactional
	void setVisible(long id, boolean visible) {
		if (books.setVisible(id, visible) == 0) {
			throw ApiException.notFound();
		}
	}

	/** Books that are already gone are skipped. */
	@Transactional
	void delete(Collection<Long> ids) {
		// Waits for orders that are being placed with these books.
		List<Book> found = books.findAndLockAll(ids);
		photos.release(found.stream().map(Book::getId).toList());
		books.deleteAllInBatch(found);
	}

	/** Deletes every book that the search with this text finds. An empty text finds all books. */
	@Transactional
	void deleteFound(String text) {
		delete(books.findIds(Text.searchPattern(text)));
	}

	private long save(Book book, BookInput input) {
		if (input.condition().needsNotes() && Text.clean(input.conditionNotes()) == null) {
			throw ApiException.invalid("conditionNotes", "REQUIRED");
		}
		Category category = categories.findById(input.categoryId())
				.orElseThrow(() -> ApiException.invalid("categoryId", "INVALID"));
		book.update(input, category);
		long id = books.saveAndFlush(book).getId();
		photos.attach(id, input.photoIds());
		events.publishEvent(new BookSaved(id));
		return id;
	}
}
