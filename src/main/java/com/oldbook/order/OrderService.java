package com.oldbook.order;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.oldbook.catalog.Book;
import com.oldbook.catalog.BookRepository;
import com.oldbook.common.ApiError;
import com.oldbook.common.ApiException;
import com.oldbook.common.AttemptLimiter;
import com.oldbook.customer.CustomerService;
import com.oldbook.store.StoreService;
import com.oldbook.store.StoreSettings;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class OrderService {

	private static final int MAX_NEW_ORDERS_PER_PHONE = 3;
	/** Larger totals do not fit into the column of the database. */
	private static final long MAX_SUBTOTAL = 2_000_000_000;

	record UnavailableBook(long bookId, int available) {
	}

	record NewPrice(long bookId, int price) {
	}

	private final OrderRepository orders;
	private final BookRepository books;
	private final StoreService store;
	private final AttemptLimiter limiter;
	private final CustomerService customers;
	private final OrderEmails emails;

	OrderService(OrderRepository orders, BookRepository books, StoreService store, AttemptLimiter limiter,
			CustomerService customers, OrderEmails emails) {
		this.orders = orders;
		this.books = books;
		this.store = store;
		this.limiter = limiter;
		this.customers = customers;
		this.emails = emails;
	}

	/**
	 * Saves the complete order and takes its copies out of stock, or changes nothing at all.
	 *
	 * @param customerId the signed-in customer who gets the order, or null for a guest
	 */
	@Transactional
	Order place(OrderInput input, String visitorId, String browserHash, Long customerId) {
		if (customerId != null) {
			customers.hold(customerId);
		}
		// Requests from the same visitor, or for the same phone number, wait here for each other.
		limiter.lockOrders(visitorId, input.phone());

		Optional<Order> earlier = orders.findByIdempotencyKey(input.idempotencyKey());
		if (earlier.isPresent()) {
			// The customer pressed the button twice, or the first answer got lost.
			return earlier.filter(order -> order.getBrowserHash().equals(browserHash))
					.orElseThrow(() -> ApiException.invalid("idempotencyKey", "INVALID"));
		}

		limiter.countOrder(visitorId);
		if (orders.countByPhoneAndStatus(input.phone(), OrderStatus.NEW) >= MAX_NEW_ORDERS_PER_PHONE) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_NEW_ORDERS");
		}

		StoreSettings settings = store.settings();
		checkSettings(input, settings);
		Map<Long, Book> locked = lockBooks(input.items());
		checkBooks(input.items(), locked);
		checkPrices(input, locked, settings);
		if (subtotal(input, locked) > MAX_SUBTOTAL) {
			throw ApiException.invalid("items", "INVALID");
		}

		List<OrderItem> items = input.items().stream()
				.map(item -> OrderItem.of(locked.get(item.bookId()), item.quantity()))
				.toList();
		input.items().forEach(item -> locked.get(item.bookId()).reserve(item.quantity()));
		Order order = orders.save(new Order(OrderCode.create(), input, emailFor(input, customerId), items,
				settings.freeDeliveryFromFor(subtotal(input, locked)), browserHash, customerId));
		emails.addForNewOrder(order);
		return order;
	}

	/**
	 * What the customer entered comes first, also when that is nothing. A page that did not ask, for example because it
	 * was open before emails were turned on, must not cost a customer whose address is known the emails.
	 */
	private String emailFor(OrderInput input, Long customerId) {
		if (input.email() != null) {
			return input.email().isEmpty() ? null : input.email();
		}
		return customerId != null && emails.areOn() ? customers.email(customerId).orElse(null) : null;
	}

	/** An order, but only for the browser that placed it. */
	@Transactional(readOnly = true)
	Order getForBrowser(String code, String browserHash) {
		return orders.findByCodeAndBrowserHash(code, browserHash).orElseThrow(ApiException::notFound);
	}

	/** An order, for a customer who knows both its code and its phone number. */
	@Transactional(readOnly = true)
	Order find(String code, String phone) {
		return orders.findByCodeAndPhone(code, phone).orElseThrow(ApiException::notFound);
	}

	private static void checkSettings(OrderInput input, StoreSettings settings) {
		if (!settings.isCheckoutOpen()) {
			throw new ApiException(HttpStatus.CONFLICT, "CHECKOUT_CLOSED");
		}
		if (!settings.paymentMethods().contains(input.paymentMethod())) {
			throw new ApiException(HttpStatus.CONFLICT, "PAYMENT_METHOD_UNAVAILABLE");
		}
	}

	/** Until this order is finished, nobody else can order or change these books. */
	private Map<Long, Book> lockBooks(List<OrderInput.Item> items) {
		List<Long> ids = items.stream().map(OrderInput.Item::bookId).distinct().toList();
		if (ids.size() < items.size()) {
			throw ApiException.invalid("items", "INVALID");
		}
		return books.findAndLockAll(ids).stream().collect(Collectors.toMap(Book::getId, Function.identity()));
	}

	private static void checkBooks(List<OrderInput.Item> items, Map<Long, Book> books) {
		List<UnavailableBook> unavailable = items.stream()
				.filter(item -> available(books.get(item.bookId())) < item.quantity())
				.map(item -> new UnavailableBook(item.bookId(), available(books.get(item.bookId()))))
				.toList();
		if (!unavailable.isEmpty()) {
			throw new ApiException(HttpStatus.CONFLICT,
					new ApiError("BOOK_UNAVAILABLE", List.of(), Map.of("books", unavailable)));
		}
	}

	/** The price of the books now, which can differ from what the customer saw. */
	private static long subtotal(OrderInput input, Map<Long, Book> books) {
		return input.items().stream()
				.mapToLong(item -> (long) books.get(item.bookId()).getPrice() * item.quantity())
				.sum();
	}

	private static void checkPrices(OrderInput input, Map<Long, Book> books, StoreSettings settings) {
		long subtotal = subtotal(input, books);
		int deliveryFee = settings.deliveryFeeFor(subtotal);
		List<NewPrice> changed = input.items().stream()
				.filter(item -> books.get(item.bookId()).getPrice() != item.price())
				.map(item -> new NewPrice(item.bookId(), books.get(item.bookId()).getPrice()))
				.toList();
		Map<String, Object> details = new LinkedHashMap<>();
		if (!changed.isEmpty()) {
			details.put("prices", changed);
		}
		if (deliveryFee != input.deliveryFee()) {
			details.put("deliveryFee", deliveryFee);
			if (settings.freeDeliveryFromFor(subtotal) != null) {
				details.put("freeDeliveryFrom", settings.freeDeliveryFromFor(subtotal));
			}
		}
		if (!details.isEmpty()) {
			throw new ApiException(HttpStatus.CONFLICT, new ApiError("PRICE_CHANGED", List.of(), details));
		}
	}

	private static int available(Book book) {
		return book == null || !book.isVisible() ? 0 : book.getQuantity();
	}
}
