package com.oldbook.order;

import com.oldbook.common.Text;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** A shipping code corrected by the owner. */
record ShippingInput(@NotNull Integer version,
		@NotNull @Size(max = MAX_CODE) @Pattern(regexp = CODE_PATTERN) String shippingCode,
		@Size(max = MAX_CARRIER) String carrier) {

	static final int MAX_CODE = 50;
	static final int MAX_CARRIER = 100;

	/** Delivery companies use letters, digits and a few signs. */
	static final String CODE_PATTERN = "[0-9A-Za-z ._/-]*";

	ShippingInput {
		shippingCode = Text.clean(shippingCode);
		carrier = Text.clean(carrier);
	}
}
