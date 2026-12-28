package com.oldbook.order;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.oldbook.catalog.Book;
import com.oldbook.catalog.BookRepository;
import com.oldbook.common.ApiError;
import com.oldbook.common.ApiException;
import com.oldbook.common.PhoneNumber;
import com.oldbook.common.Text;
import com.oldbook.order.OrderEmails.Kind;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What the owner can do with orders. The rules for each change are in Order. */
@Service
class OwnerOrderService {

	private static final int PAGE_SIZE = 20;

	/** The days in the search are days in Vietnam, wherever the server is. */
	private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");

	private static final LocalDate FIRST_DAY = LocalDate.of(2000, 1, 1);
	private static final LocalDate LAST_DAY = LocalDate.of(9999, 12, 31);

	private final OrderRepository orders;
	private final BookRepository books;
	private final OrderEmails emails;

	OwnerOrderService(OrderRepository orders, BookRepository books, OrderEmails emails) {
		this.orders = orders;
		this.books = books;
		this.emails = emails;
	}

	/**
	 * Newest first. The text can be part of an order code or phone number. A missing filter finds everything.
	 *
	 * @param from the first day to include
	 * @param to the last day to include
	 */
	@Transactional(readOnly = true)
	Page<Order> search(String text, OrderStatus status, PaymentStatus payment, LocalDate from, LocalDate to,
			Long customerId, int page) {
		LocalDate first = from == null ? FIRST_DAY : from;
		LocalDate last = to == null ? LAST_DAY : to;
		if (first.isAfter(last) || last.isAfter(LAST_DAY)) {
			throw ApiException.invalid("to", "INVALID");
		}
		String cleaned = text == null ? "" : text;
		Collection<OrderStatus> statuses = status == null ? EnumSet.allOf(OrderStatus.class) : List.of(status);
		Collection<PaymentStatus> payments = payment == null ? EnumSet.allOf(PaymentStatus.class) : List.of(payment);
		return orders.search(cleaned.toUpperCase(Locale.ROOT), PhoneNumber.normalize(cleaned), statuses, payments,
				first.atStartOfDay(VIETNAM).toInstant(), last.plusDays(1).atStartOfDay(VIETNAM).toInstant(), customerId,
				PageRequest.of(page - 1, PAGE_SIZE, Sort.by(Sort.Direction.DESC, "id")));
	}

	@Transactional(readOnly = true)
	int countNew() {
		return orders.countByStatus(OrderStatus.NEW);
	}

	@Transactional(readOnly = true)
	OwnerOrder get(String code) {
		return describe(orders.findByCode(code).orElseThrow(ApiException::notFound));
	}

	/**
	 * @param returnToStock only used when a delivery failed. Cancelling earlier always returns the copies.
	 * @param shippingCode see Order.changeStatus
	 * @param cancelReason see Order.changeStatus
	 */
	@Transactional
	OwnerOrder changeStatus(String code, int version, OrderStatus status, Boolean returnToStock,
			String shippingCode, String carrier, String cancelReason) {
		return change(code, version, order -> {
			boolean deliveryFailed = order.getStatus() == OrderStatus.SHIPPED && status == OrderStatus.CANCELLED;
			if (deliveryFailed && returnToStock == null) {
				throw ApiException.invalid("returnToStock", "REQUIRED");
			}
			order.changeStatus(status, shippingCode, carrier, cancelReason);
			if (status == OrderStatus.CANCELLED && (!deliveryFailed || returnToStock)) {
				returnToStock(order);
			}
			switch (status) {
				case CONFIRMED -> emails.add(order, Kind.CONFIRMED);
				case SHIPPED -> emails.add(order, Kind.SHIPPED);
				case COMPLETED -> emails.add(order, Kind.COMPLETED);
				case CANCELLED -> emails.add(order, Kind.CANCELLED);
				case NEW -> {
					// No order goes back to this status.
				}
			}
		});
	}

	@Transactional
	OwnerOrder changePayment(String code, int version, PaymentStatus status) {
		return change(code, version, order -> order.changePayment(status));
	}

	@Transactional
	OwnerOrder correctDelivery(String code, DeliveryInput input) {
		return change(code, input.version(), order -> order.correctDelivery(input));
	}

	@Transactional
	OwnerOrder correctShipping(String code, ShippingInput input) {
		return change(code, input.version(), order -> {
			if (order.correctShipping(input.shippingCode(), input.carrier())) {
				emails.addForNewShippingCode(order);
			}
		});
	}

	@Transactional
	OwnerOrder saveNote(String code, int version, String note) {
		return change(code, version, order -> order.setOwnerNote(note));
	}

	/** Changes the version of the order that the owner saw, or tells them what it looks like now. */
	private OwnerOrder change(String code, int version, Consumer<Order> change) {
		// A second change to the same order waits here until the first one is finished.
		Order order = orders.findAndLock(code).orElseThrow(ApiException::notFound);
		if (order.getVersion() != version) {
			throw new ApiException(HttpStatus.CONFLICT,
					new ApiError("ORDER_CHANGED", List.of(), Map.of("order", describe(order))));
		}
		change.accept(order);
		// Raises the version now, so the answer contains the new one.
		orders.flush();
		return describe(order);
	}

	private OwnerOrder describe(Order order) {
		return OwnerOrder.of(order, emails.of(order));
	}

	private void returnToStock(Order order) {
		Map<Long, Book> locked = books.findAndLockAll(order.getItems().stream().map(OrderItem::bookId).toList())
				.stream().collect(Collectors.toMap(Book::getId, Function.identity()));
		// Copies of a book that the owner deleted have no place to go.
		order.getItems().stream().filter(item -> locked.containsKey(item.bookId()))
				.forEach(item -> locked.get(item.bookId()).release(item.quantity()));
	}
}
