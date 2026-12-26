package com.oldbook.catalog;

import java.time.Clock;
import java.util.List;

import com.oldbook.catalog.BookViews.BookDetail;
import com.oldbook.common.ApiException;
import com.oldbook.common.FieldMessage;
import com.oldbook.photo.CoverStore;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Everything the administrator can do to a book. */
@Service
@Transactional
public class BookService {

	private final BookRepository books;
	private final CategoryRepository categories;
	private final CoverStore covers;
	private final Clock clock;

	BookService(BookRepository books, CategoryRepository categories, CoverStore covers, Clock clock) {
		this.books = books;
		this.categories = categories;
		this.covers = covers;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public BookDetail get(long id) {
		return BookDetail.of(find(id));
	}

	public BookDetail create(BookInput input) {
		Book book = new Book();
		book.edit(input, category(input.categoryId()));
		return BookDetail.of(books.saveAndFlush(book));
	}

	public BookDetail update(long id, BookInput input) {
		Book book = find(id);
		if (input.version() == null || input.version() != book.getVersion()) {
			throw new ApiException(HttpStatus.CONFLICT, "Sách đã được sửa ở nơi khác. Vui lòng tải lại trang.");
		}
		String before = book.getContentHash();
		book.edit(input, category(input.categoryId()));
		BookDetail saved = BookDetail.of(books.saveAndFlush(book));
		if (!before.equals(book.getContentHash())) {
			books.forgetRefusals(id);
		}
		return saved;
	}

	public BookDetail changeStatus(long id, BookStatus status) {
		Book book = find(id);
		book.changeStatus(status, clock.instant());
		return BookDetail.of(books.saveAndFlush(book));
	}

	/** Removes the record for good. The cover file goes once the record is really gone. */
	public void delete(long id) {
		Book book = find(id);
		books.delete(book);
		deleteAfterCommit(book.getCover());
	}

	/** Links a stored cover file, or none, and removes the previous file. */
	public BookDetail setCover(long id, String file) {
		Book book = find(id);
		String previous = book.replaceCover(file);
		BookDetail saved = BookDetail.of(books.saveAndFlush(book));
		deleteAfterCommit(previous);
		return saved;
	}

	private void deleteAfterCommit(String file) {
		if (file == null) {
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				covers.delete(file);
			}
		});
	}

	private Book find(long id) {
		return books.findById(id).orElseThrow(() -> ApiException.notFound("Không tìm thấy cuốn sách này."));
	}

	private Category category(Long id) {
		if (id == null) {
			return null;
		}
		return categories.findById(id).orElseThrow(() -> ApiException.invalid(
				List.of(new FieldMessage("categoryId", "Thể loại không tồn tại."))));
	}
}
