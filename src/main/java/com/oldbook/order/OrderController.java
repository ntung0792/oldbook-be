package com.oldbook.order;

import java.time.Instant;
import java.util.List;

import com.oldbook.catalog.BookCondition;
import com.oldbook.common.VisitorId;
import com.oldbook.store.BankDetails;
import com.oldbook.store.PaymentMethod;
import com.oldbook.store.StoreService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Ordering, for customers. */
@RestController
@RequestMapping("/api/orders")
class OrderController {

	record PlacedOrder(@NotNull String code) {
	}

	/** @param bank where to send the money. Missing when no transfer is expected. */
	record Confirmation(@NotNull String code, @NotNull Instant placedAt, @NotNull List<OrderedBook> items,
			@NotNull Integer subtotal, @NotNull Integer deliveryFee, @NotNull Integer total,
			@NotNull PaymentMethod paymentMethod, BankDetails bank) {
	}

	record OrderedBook(@NotNull String title, @NotNull BookCondition condition, @NotNull Integer price,
			@NotNull Integer quantity) {
	}

	private final OrderService orders;
	private final StoreService store;
	private final VisitorId visitorId;
	private final BrowserCookie browserCookie;

	OrderController(OrderService orders, StoreService store, VisitorId visitorId, BrowserCookie browserCookie) {
		this.orders = orders;
		this.store = store;
		this.visitorId = visitorId;
		this.browserCookie = browserCookie;
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	ResponseEntity<PlacedOrder> place(@Valid @RequestBody OrderInput input,
			@CookieValue(name = BrowserCookie.NAME, required = false) String cookie, HttpServletRequest request) {
		String browser = cookie == null || cookie.isBlank() ? browserCookie.valueFor(input.idempotencyKey()) : cookie;
		Order order = orders.place(input, visitorId.of(request.getRemoteAddr()), browserCookie.hash(browser));
		return ResponseEntity.status(HttpStatus.CREATED)
				.header(HttpHeaders.SET_COOKIE, browserCookie.create(browser).toString())
				.body(new PlacedOrder(order.getCode()));
	}

	@GetMapping("/{code}/confirmation")
	Confirmation confirmation(@PathVariable String code,
			@CookieValue(name = BrowserCookie.NAME, defaultValue = "") String cookie) {
		Order order = orders.getForBrowser(code, browserCookie.hash(cookie));
		List<OrderedBook> items = order.getItems().stream()
				.map(item -> new OrderedBook(item.title(), item.condition(), item.price(), item.quantity()))
				.toList();
		return new Confirmation(order.getCode(), order.getCreatedAt(), items, order.getSubtotal(),
				order.getDeliveryFee(), order.getTotal(), order.getPaymentMethod(),
				order.awaitsTransfer() ? store.settings().bank() : null);
	}
}
