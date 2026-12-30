package com.oldbook.catalog;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.oldbook.catalog.CatalogueController.BookList;
import com.oldbook.catalog.CatalogueController.BookPage;
import com.oldbook.catalog.CatalogueController.BookPhoto;
import com.oldbook.catalog.CatalogueController.Cart;
import com.oldbook.catalog.CatalogueController.CartItem;
import com.oldbook.catalog.CatalogueController.CartItemInput;
import com.oldbook.common.ApiException;
import com.oldbook.common.Text;
import com.oldbook.photo.Photo;
import com.oldbook.photo.PhotoService;
import com.oldbook.store.StoreService;
import com.oldbook.store.StoreSettings;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class CatalogueService {

	/** The most copies in one order. For more, the customer contacts the store. */
	public static final int MAX_COPIES = 10;

	private static final int PAGE_SIZE = 20;

	/** An empty list of categories or conditions means all of them. */
	record Filter(String text, List<Long> categories, List<BookCondition> conditions, int minPrice, int maxPrice) {
	}

	private final BookRepository books;
	private final CategoryRepository categories;
	private final PhotoService photos;
	private final StoreService store;

	CatalogueService(BookRepository books, CategoryRepository categories, PhotoService photos, StoreService store) {
		this.books = books;
		this.categories = categories;
		this.photos = photos;
		this.store = store;
	}

	List<CategoryWithCount> categories() {
		return CategoryWithCount.sorted(categories.findAvailableWithCount());
	}

	/** Books that can be bought now. */
	BookList search(Filter filter, BookSort sort, int page) {
		List<BookCondition> conditions = filter.conditions().isEmpty() ? List.of(BookCondition.values())
				: filter.conditions();
		Page<Book> found = books.searchAvailable(Text.searchPattern(filter.text()), filter.categories().isEmpty(),
				filter.categories(), conditions, filter.minPrice(), filter.maxPrice(),
				PageRequest.of(page - 1, PAGE_SIZE, sort.sort()));
		return new BookList(cards(found.getContent()), found.getTotalElements(), found.getTotalPages());
	}

	BookPage book(long id) {
		Book book = books.findByIdAndVisibleTrue(id).orElseThrow(ApiException::notFound);
		List<BookPhoto> bookPhotos = photos.ofBooks(List.of(id)).get(id).stream()
				.map(photo -> new BookPhoto(photo.smallUrl(), photo.largeUrl())).toList();
		return new BookPage(id, book.getTitle(), book.getAuthor(), book.getCategory().getName(), book.getCondition(),
				book.getConditionNotes(), book.getPrice(), book.getQuantity(), bookPhotos, book.getPublisher(),
				book.getPublishedYear(), book.getDescription());
	}

	/** All books that can be bought now, newest first, for the AI assistant. */
	public List<BookForSale> booksForSale(Collection<Long> ids) {
		return books.findForSale(ids);
	}

	public int countForSale() {
		return books.countForSale();
	}

	/** Cards of these books in this order. Books that can no longer be bought are left out. */
	public List<BookCard> cardsForSale(List<Long> ids) {
		Map<Long, Book> found = books.findByIdInAndVisibleTrue(ids).stream().filter(book -> book.getQuantity() > 0)
				.collect(Collectors.toMap(Book::getId, Function.identity()));
		return cards(ids.stream().filter(found::containsKey).map(found::get).toList());
	}

	Cart checkCart(List<CartItemInput> items) {
		List<Long> ids = items.stream().map(CartItemInput::bookId).distinct().toList();
		if (ids.size() < items.size()) {
			// The copies of a repeated book would be counted twice.
			throw ApiException.invalid("items", "INVALID");
		}
		List<Book> found = books.findByIdInAndVisibleTrue(ids);
		Map<Long, Integer> quantities = found.stream().collect(Collectors.toMap(Book::getId, Book::getQuantity));
		Map<Long, BookCard> cards = cards(found).stream()
				.collect(Collectors.toMap(BookCard::id, Function.identity()));

		long subtotal = 0;
		int copies = 0;
		for (CartItemInput item : items) {
			int available = quantities.getOrDefault(item.bookId(), 0);
			if (available > 0) {
				subtotal += (long) cards.get(item.bookId()).price() * Math.min(item.quantity(), available);
			}
			copies += item.quantity();
		}
		StoreSettings settings = store.settings();
		return new Cart(
				items.stream().map(item -> new CartItem(item.bookId(), quantities.getOrDefault(item.bookId(), 0),
						cards.get(item.bookId()))).toList(),
				subtotal, settings.isCheckoutOpen() ? settings.deliveryFeeFor(subtotal) : null,
				settings.freeDeliveryFromFor(subtotal), settings.isCheckoutOpen(), MAX_COPIES, copies > MAX_COPIES);
	}

	private List<BookCard> cards(List<Book> found) {
		Map<Long, List<Photo>> covers = photos.ofBooks(found.stream().map(Book::getId).toList());
		return found.stream()
				.map(book -> new BookCard(book.getId(), book.getTitle(), book.getAuthor(), book.getCondition(),
						book.getPrice(), covers.get(book.getId()).getFirst().smallUrl()))
				.toList();
	}
}
