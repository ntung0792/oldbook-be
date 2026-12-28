package com.oldbook.order;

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

	private final OrderRepository orders;
	private final BookRepository books;

	OwnerOrderService(OrderRepository orders, BookRepository books) {
		this.orders = orders;
		this.books = books;
	}

	/** Newest first. The text can be part of an order code or phone number. A missing filter finds everything. */
	@Transactional(readOnly = true)
	Page<Order> search(String text, OrderStatus status, PaymentStatus payment, Long customerId, int page) {
		String cleaned = text == null ? "" : text;
		Collection<OrderStatus> statuses = status == null ? EnumSet.allOf(OrderStatus.class) : List.of(status);
		Collection<PaymentStatus> payments = payment == null ? EnumSet.allOf(PaymentStatus.class) : List.of(payment);
		return orders.search(cleaned.toUpperCase(Locale.ROOT), PhoneNumber.normalize(cleaned), statuses, payments,
				customerId, PageRequest.of(page - 1, PAGE_SIZE, Sort.by(Sort.Direction.DESC, "id")));
	}

	@Transactional(readOnly = true)
	int countNew() {
		return orders.countByStatus(OrderStatus.NEW);
	}

	@Transactional(readOnly = true)
	OwnerOrder get(String code) {
		return OwnerOrder.of(orders.findByCode(code).orElseThrow(ApiException::notFound));
	}

	/**
	 * @param returnToStock only used when a delivery failed. Cancelling earlier always returns the copies.
	 * @param shippingCode see Order.changeStatus
	 */
	@Transactional
	OwnerOrder changeStatus(String code, int version, OrderStatus status, Boolean returnToStock,
			String shippingCode, String carrier) {
		return change(code, version, order -> {
			boolean deliveryFailed = order.getStatus() == OrderStatus.SHIPPED && status == OrderStatus.CANCELLED;
			if (deliveryFailed && returnToStock == null) {
				throw ApiException.invalid("returnToStock", "REQUIRED");
			}
			order.changeStatus(status, shippingCode, carrier);
			if (status == OrderStatus.CANCELLED && (!deliveryFailed || returnToStock)) {
				returnToStock(order);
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
		return change(code, input.version(), order -> order.correctShipping(input.shippingCode(), input.carrier()));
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
					new ApiError("ORDER_CHANGED", List.of(), Map.of("order", OwnerOrder.of(order))));
		}
		change.accept(order);
		// Raises the version now, so the answer contains the new one.
		orders.flush();
		return OwnerOrder.of(order);
	}

	private void returnToStock(Order order) {
		Map<Long, Book> locked = books.findAndLockAll(order.getItems().stream().map(OrderItem::bookId).toList())
				.stream().collect(Collectors.toMap(Book::getId, Function.identity()));
		order.getItems().forEach(item -> locked.get(item.bookId()).release(item.quantity()));
	}
}
