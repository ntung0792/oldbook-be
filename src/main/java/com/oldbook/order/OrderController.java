package com.oldbook.order;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.common.PhoneNumber;
import com.oldbook.common.Text;
import com.oldbook.common.VisitorId;
import com.oldbook.signin.CurrentLogin;
import com.oldbook.store.BankDetails;
import com.oldbook.store.PaymentMethod;
import com.oldbook.store.StoreService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
			@NotNull Integer subtotal, @NotNull Integer deliveryFee, Integer freeDeliveryFrom, @NotNull Integer total,
			@NotNull PaymentMethod paymentMethod, @NotNull PaymentStatus paymentStatus, BankDetails bank) {
	}

	/** A wrong value of any kind only gives "not found", so the answer never tells which one is wrong. */
	record LookupInput(@NotNull @Size(max = 100) String code, @NotNull @Size(max = 100) String phone) {

		LookupInput {
			code = Text.clean(code);
			code = code == null ? null : code.toUpperCase(Locale.ROOT);
			phone = Text.clean(phone);
			phone = phone == null ? null : PhoneNumber.normalize(phone);
		}
	}

	private final OrderService orders;
	private final StoreService store;
	private final VisitorId visitorId;
	private final BrowserCookie browserCookie;
	private final AttemptLimiter limiter;

	OrderController(OrderService orders, StoreService store, VisitorId visitorId, BrowserCookie browserCookie,
			AttemptLimiter limiter) {
		this.orders = orders;
		this.store = store;
		this.visitorId = visitorId;
		this.browserCookie = browserCookie;
		this.limiter = limiter;
	}

	/** The input says whether the order is for an account. Which account it is always comes from the access token. */
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	ResponseEntity<PlacedOrder> place(@Valid @RequestBody OrderInput input,
			@CookieValue(name = BrowserCookie.NAME, required = false) String cookie, HttpServletRequest request,
			@AuthenticationPrincipal CurrentLogin login) {
		Long customerId = Boolean.TRUE.equals(input.forAccount()) ? CurrentLogin.customerId(login) : null;
		String browser = cookie == null || cookie.isBlank() ? browserCookie.valueFor(input.idempotencyKey()) : cookie;
		Order order = orders.place(input, visitorId.of(request.getRemoteAddr()), browserCookie.hash(browser),
				customerId);
		return ResponseEntity.status(HttpStatus.CREATED)
				.header(HttpHeaders.SET_COOKIE, browserCookie.create(browser).toString())
				.body(new PlacedOrder(order.getCode()));
	}

	@GetMapping("/{code}/confirmation")
	Confirmation confirmation(@PathVariable String code,
			@CookieValue(name = BrowserCookie.NAME, defaultValue = "") String cookie) {
		Order order = orders.getForBrowser(code, browserCookie.hash(cookie));
		return new Confirmation(order.getCode(), order.getCreatedAt(), OrderedBook.listOf(order),
				order.getSubtotal(), order.getDeliveryFee(), order.getFreeDeliveryFrom(), order.getTotal(),
				order.getPaymentMethod(), order.getPaymentStatus(),
				order.awaitsTransfer() ? store.settings().bank() : null);
	}

	/** Uses POST, so the phone number never appears in an address. */
	@PostMapping("/lookup")
	FoundOrder lookup(@Valid @RequestBody LookupInput input, HttpServletRequest request) {
		Order order = limiter.run(Kind.LOOKUP, visitorId.of(request.getRemoteAddr()),
				() -> orders.find(input.code(), input.phone()));
		return FoundOrder.of(order, store.settings().bank());
	}
}
