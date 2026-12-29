package com.oldbook.order;

import java.time.Instant;
import java.util.List;

import com.oldbook.store.BankDetails;
import com.oldbook.store.PaymentMethod;
import jakarta.validation.constraints.NotNull;

/**
 * An order as the customer who placed it sees it, with full delivery details. The owner's note is left out.
 *
 * @param bank where to send the money. Missing when no transfer is expected.
 */
record CustomerOrder(@NotNull String code, @NotNull Instant placedAt, @NotNull OrderStatus status,
		@NotNull PaymentStatus paymentStatus, @NotNull PaymentMethod paymentMethod, @NotNull List<OrderedBook> items,
		@NotNull Integer subtotal, @NotNull Integer deliveryFee, Integer freeDeliveryFrom,
		@NotNull Integer total, @NotNull String recipientName, @NotNull String phone, @NotNull String province, @NotNull String ward,
		@NotNull String street, String deliveryNote, BankDetails bank, String shippingCode, String carrier,
		String cancelReason) {

	static CustomerOrder of(Order order, BankDetails storeAccount) {
		return new CustomerOrder(order.getCode(), order.getCreatedAt(), order.getStatus(), order.getPaymentStatus(),
				order.getPaymentMethod(), OrderedBook.listOf(order), order.getSubtotal(), order.getDeliveryFee(),
				order.getFreeDeliveryFrom(), order.getTotal(), order.getRecipientName(), order.getPhone(),
				order.getProvince(), order.getWard(), order.getStreet(), order.getDeliveryNote(), order.awaitsTransfer() ? storeAccount : null,
				order.getShippingCode(), order.getCarrier(), order.getCancelReason());
	}
}
