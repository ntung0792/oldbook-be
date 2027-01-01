package com.oldbook.order;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.oldbook.common.EmailAddress;
import com.oldbook.common.PhoneNumber;
import com.oldbook.common.Province;
import com.oldbook.common.Text;
import com.oldbook.store.PaymentMethod;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Everything the customer reviewed before ordering. The texts are cleaned before they are checked.
 *
 * @param idempotencyKey a random value that the browser creates once for each order it reviews
 * @param deliveryFee the fee the customer saw
 * @param email empty when the customer wants no emails about the order. Missing when the page did not ask, and then the
 * address of the linked Google account is used.
 * @param forAccount whether the page said that the order goes to the customer's account. Missing means no.
 */
record OrderInput(
		@NotNull UUID idempotencyKey,
		@NotEmpty @Size(max = 1000) List<@NotNull @Valid Item> items,
		@NotNull Integer deliveryFee,
		@NotNull @Size(min = 2, max = 100) String recipientName,
		@NotNull @Pattern(regexp = PhoneNumber.PATTERN) String phone,
		@Size(max = EmailAddress.MAX_LENGTH) @Pattern(regexp = "|" + EmailAddress.PATTERN) String email,
		@NotNull Province province,
		@NotNull @Size(max = 100) String ward,
		@NotNull @Size(min = 5, max = 200) String street,
		@Size(max = 500) String deliveryNote,
		@NotNull PaymentMethod paymentMethod,
		Boolean forAccount) {

	/** @param price the price the customer saw for one copy */
	record Item(@NotNull Long bookId, @NotNull @Min(1) @Max(999) Integer quantity, @NotNull Integer price) {
	}

	OrderInput {
		recipientName = Text.clean(recipientName);
		phone = Text.clean(phone);
		phone = phone == null ? null : PhoneNumber.normalize(phone);
		email = email == null ? null : Objects.requireNonNullElse(Text.clean(email), "");
		ward = Text.clean(ward);
		street = Text.clean(street);
		deliveryNote = Text.clean(deliveryNote);
	}
}
