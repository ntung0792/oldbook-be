package com.oldbook.order;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.oldbook.common.Text;
import com.oldbook.store.PaymentMethod;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Order management. Every change returns the order as it is afterwards. */
@RestController
@RequestMapping("/api/admin/orders")
class OwnerOrderController {

	/**
	 * @param q part of an order code or phone number
	 * @param from the first day, in Vietnamese time
	 * @param to the last day, which is included
	 * @param customerId only orders placed with this account
	 */
	record OrderSearch(@Size(max = 100) String q, OrderStatus status, PaymentStatus paymentStatus, LocalDate from,
			LocalDate to, Long customerId, @NotNull @Min(1) @Max(100_000) Integer page) {

		OrderSearch {
			q = Text.clean(q);
		}
	}

	record OwnerOrderList(@NotNull List<OwnerOrderRow> orders, @NotNull Long total, @NotNull Integer pages) {
	}

	/** @param transferOverdue the store has waited for the transfer for more than 48 hours */
	record OwnerOrderRow(@NotNull String code, @NotNull Instant placedAt, @NotNull String recipientName,
			@NotNull String phone, @NotNull PaymentMethod paymentMethod, @NotNull PaymentStatus paymentStatus,
			@NotNull Integer total, @NotNull OrderStatus status, @NotNull Boolean transferOverdue) {
	}

	record NewOrders(@NotNull Integer count) {
	}

	/**
	 * @param returnToStock needed only to cancel a shipped order
	 * @param shippingCode needed only to ship an order
	 * @param carrier the delivery company, only when shipping
	 * @param cancelReason needed only to cancel an order. The customer sees it.
	 */
	record StatusChange(@NotNull Integer version, @NotNull OrderStatus status, Boolean returnToStock,
			@Size(max = ShippingInput.MAX_CODE) @Pattern(regexp = ShippingInput.CODE_PATTERN) String shippingCode,
			@Size(max = ShippingInput.MAX_CARRIER) String carrier, @Size(max = 300) String cancelReason) {

		StatusChange {
			shippingCode = Text.clean(shippingCode);
			carrier = Text.clean(carrier);
			cancelReason = Text.clean(cancelReason);
		}
	}

	record PaymentChange(@NotNull Integer version, @NotNull PaymentStatus paymentStatus) {
	}

	record NoteInput(@NotNull Integer version, @Size(max = 1000) String note) {

		NoteInput {
			note = Text.clean(note);
		}
	}

	private final OwnerOrderService orders;

	OwnerOrderController(OwnerOrderService orders) {
		this.orders = orders;
	}

	/** Uses POST, so a phone number never appears in an address. */
	@PostMapping("/search")
	OwnerOrderList search(@Valid @RequestBody OrderSearch input) {
		Page<Order> found = orders.search(input.q(), input.status(), input.paymentStatus(), input.from(),
				input.to(), input.customerId(), input.page());
		return new OwnerOrderList(found.map(OwnerOrderController::row).toList(), found.getTotalElements(),
				found.getTotalPages());
	}

	@GetMapping("/new-count")
	NewOrders newCount() {
		return new NewOrders(orders.countNew());
	}

	@GetMapping("/{code}")
	OwnerOrder get(@PathVariable String code) {
		return orders.get(code);
	}

	@PutMapping("/{code}/status")
	OwnerOrder changeStatus(@PathVariable String code, @Valid @RequestBody StatusChange input) {
		return orders.changeStatus(code, input.version(), input.status(), input.returnToStock(), input.shippingCode(),
				input.carrier(), input.cancelReason());
	}

	@PutMapping("/{code}/payment")
	OwnerOrder changePayment(@PathVariable String code, @Valid @RequestBody PaymentChange input) {
		return orders.changePayment(code, input.version(), input.paymentStatus());
	}

	@PutMapping("/{code}/delivery")
	OwnerOrder correctDelivery(@PathVariable String code, @Valid @RequestBody DeliveryInput input) {
		return orders.correctDelivery(code, input);
	}

	@PutMapping("/{code}/shipping")
	OwnerOrder correctShipping(@PathVariable String code, @Valid @RequestBody ShippingInput input) {
		return orders.correctShipping(code, input);
	}

	@PutMapping("/{code}/note")
	OwnerOrder saveNote(@PathVariable String code, @Valid @RequestBody NoteInput input) {
		return orders.saveNote(code, input.version(), input.note());
	}

	private static OwnerOrderRow row(Order order) {
		return new OwnerOrderRow(order.getCode(), order.getCreatedAt(), order.getRecipientName(), order.getPhone(),
				order.getPaymentMethod(), order.getPaymentStatus(), order.getTotal(), order.getStatus(),
				order.isTransferOverdue());
	}
}
