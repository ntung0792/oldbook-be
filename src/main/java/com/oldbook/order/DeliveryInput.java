package com.oldbook.order;

import com.oldbook.common.EmailAddress;
import com.oldbook.common.PhoneNumber;
import com.oldbook.common.Province;
import com.oldbook.common.Text;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Delivery details corrected by the owner. The rules are the same as at checkout, see OrderInput. */
record DeliveryInput(
		@NotNull Integer version,
		@NotNull @Size(min = 2, max = 100) String recipientName,
		@NotNull @Pattern(regexp = PhoneNumber.PATTERN) String phone,
		@Size(max = EmailAddress.MAX_LENGTH) @Pattern(regexp = EmailAddress.PATTERN) String email,
		@NotNull Province province,
		@NotNull @Size(max = 100) String ward,
		@NotNull @Size(min = 5, max = 200) String street,
		@Size(max = 500) String deliveryNote) {

	DeliveryInput {
		recipientName = Text.clean(recipientName);
		phone = Text.clean(phone);
		phone = phone == null ? null : PhoneNumber.normalize(phone);
		email = Text.clean(email);
		ward = Text.clean(ward);
		street = Text.clean(street);
		deliveryNote = Text.clean(deliveryNote);
	}
}
