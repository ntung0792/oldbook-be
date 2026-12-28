package com.oldbook.order;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.oldbook.common.ApiException;
import com.oldbook.signin.CurrentLogin;
import com.oldbook.store.StoreService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The orders of the signed-in customer. They can only be read. */
@RestController
@RequestMapping("/api/customer/orders")
class CustomerOrderController {

	private static final int PAGE_SIZE = 10;
	private static final Set<OrderStatus> UNFINISHED = Set.of(OrderStatus.NEW, OrderStatus.CONFIRMED,
			OrderStatus.SHIPPED);

	/** @param unfinished the codes of all orders that are not completed or cancelled yet, on any page */
	record CustomerOrderList(@NotNull List<CustomerOrderRow> orders, @NotNull Long total, @NotNull Integer pages,
			@NotNull List<String> unfinished) {
	}

	record CustomerOrderRow(@NotNull String code, @NotNull Instant placedAt, @NotNull List<OrderedBook> items,
			@NotNull Integer total, @NotNull OrderStatus status, @NotNull PaymentStatus paymentStatus) {
	}

	private final OrderRepository orders;
	private final StoreService store;

	CustomerOrderController(OrderRepository orders, StoreService store) {
		this.orders = orders;
		this.store = store;
	}

	/** Newest first. */
	@GetMapping
	@Transactional(readOnly = true)
	CustomerOrderList list(@RequestParam(defaultValue = "1") @Min(1) @Max(100_000) int page,
			@AuthenticationPrincipal CurrentLogin login) {
		long customer = CurrentLogin.customerId(login);
		Page<Order> found = orders.findByCustomerId(customer,
				PageRequest.of(page - 1, PAGE_SIZE, Sort.by(Sort.Direction.DESC, "createdAt", "id")));
		return new CustomerOrderList(found.map(CustomerOrderController::row).toList(), found.getTotalElements(),
				found.getTotalPages(), orders.findCodes(customer, UNFINISHED));
	}

	@GetMapping("/{code}")
	CustomerOrder get(@PathVariable String code, @AuthenticationPrincipal CurrentLogin login) {
		Order order = orders.findByCodeAndCustomerId(code, CurrentLogin.customerId(login))
				.orElseThrow(ApiException::notFound);
		return CustomerOrder.of(order, store.settings().bank());
	}

	private static CustomerOrderRow row(Order order) {
		return new CustomerOrderRow(order.getCode(), order.getCreatedAt(), OrderedBook.listOf(order), order.getTotal(),
				order.getStatus(), order.getPaymentStatus());
	}
}
