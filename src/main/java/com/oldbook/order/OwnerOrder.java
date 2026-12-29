package com.oldbook.order;

import java.time.Instant;
import java.util.List;

import com.oldbook.order.OrderEmails.OrderEmail;
import com.oldbook.order.OrderEvent.Type;
import com.oldbook.store.PaymentMethod;
import jakarta.validation.constraints.NotNull;

/**
 * Everything about an order, for the owner only.
 *
 * @param version sent back with every change, so the server notices when the order changed in the meantime
 * @param emails newest first
 * @param events newest first
 */
record OwnerOrder(@NotNull String code, @NotNull Integer version, @NotNull Instant placedAt,
		@NotNull OrderStatus status, @NotNull PaymentStatus paymentStatus, @NotNull PaymentMethod paymentMethod,
		@NotNull Boolean transferOverdue, @NotNull List<OrderedBook> items, @NotNull Integer subtotal,
		@NotNull Integer deliveryFee, Integer freeDeliveryFrom, @NotNull Integer total,
		@NotNull String recipientName, @NotNull String phone,
		@NotNull String province, @NotNull String ward, @NotNull String street, String deliveryNote, String ownerNote,
		String email, String shippingCode, String carrier, String cancelReason,
		@NotNull List<OrderEmail> emails, @NotNull List<Event> events) {

	record Event(@NotNull Type type, @NotNull Instant at) {
	}

	static OwnerOrder of(Order order, List<OrderEmail> emails) {
		return new OwnerOrder(order.getCode(), order.getVersion(), order.getCreatedAt(), order.getStatus(),
				order.getPaymentStatus(), order.getPaymentMethod(), order.isTransferOverdue(),
				OrderedBook.listOf(order), order.getSubtotal(), order.getDeliveryFee(),
				order.getFreeDeliveryFrom(), order.getTotal(),
				order.getRecipientName(), order.getPhone(), order.getProvince(), order.getWard(), order.getStreet(),
				order.getDeliveryNote(), order.getOwnerNote(), order.getEmail(), order.getShippingCode(),
				order.getCarrier(), order.getCancelReason(), emails,
				order.getEvents().reversed().stream()
						.map(event -> new Event(event.getType(), event.getCreatedAt()))
						.toList());
	}
}
