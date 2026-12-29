package com.oldbook.order;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import com.oldbook.store.BankDetails;
import com.oldbook.store.PaymentMethod;
import jakarta.validation.constraints.NotNull;

/**
 * An order as order lookup shows it. The recipient's details are partly hidden here, so the full details never
 * leave the server. The email address is left out completely.
 *
 * @param bank where to send the money. Missing when no transfer is expected.
 */
record FoundOrder(@NotNull String code, @NotNull Instant placedAt, @NotNull OrderStatus status,
		@NotNull PaymentStatus paymentStatus, @NotNull PaymentMethod paymentMethod, @NotNull List<OrderedBook> items,
		@NotNull Integer subtotal, @NotNull Integer deliveryFee, Integer freeDeliveryFrom,
		@NotNull Integer total, @NotNull String recipientName, @NotNull String phone, @NotNull String address, BankDetails bank,
		String shippingCode, String carrier, String cancelReason) {

	private static final String DOT = "•";

	static FoundOrder of(Order order, BankDetails storeAccount) {
		return new FoundOrder(order.getCode(), order.getCreatedAt(), order.getStatus(), order.getPaymentStatus(),
				order.getPaymentMethod(), OrderedBook.listOf(order), order.getSubtotal(), order.getDeliveryFee(),
				order.getFreeDeliveryFrom(), order.getTotal(), hideName(order.getRecipientName()),
				hidePhone(order.getPhone()), DOT.repeat(6) + ", " + order.getProvince(), order.awaitsTransfer() ? storeAccount : null,
				order.getShippingCode(), order.getCarrier(), order.getCancelReason());
	}

	/** "Nguyễn Thị Mẫu" becomes "N••••• T•• M••". */
	static String hideName(String name) {
		return Arrays.stream(name.split("(?U)\\s+"))
				.filter(part -> !part.isEmpty())
				.map(FoundOrder::hidePart)
				.collect(Collectors.joining(" "));
	}

	private static String hidePart(String part) {
		int firstEnd = part.offsetByCodePoints(0, 1);
		// At least one dot, so a name of single letters is not shown completely.
		return part.substring(0, firstEnd) + DOT.repeat(Math.max(1, part.length() - firstEnd));
	}

	/** "0900000123" becomes "•••• ••• 123". */
	static String hidePhone(String phone) {
		return DOT.repeat(4) + " " + DOT.repeat(3) + " " + phone.substring(phone.length() - 3);
	}
}
