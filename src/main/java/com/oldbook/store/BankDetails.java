package com.oldbook.store;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** The account that receives bank transfers. A part that is not known yet is null. */
public record BankDetails(
		@Size(max = 100) String bankName,
		@Pattern(regexp = "[0-9A-Za-z .-]{0,40}") String accountNumber,
		@Size(max = 100) String accountHolder) {

	static final BankDetails EMPTY = new BankDetails(null, null, null);

	boolean isComplete() {
		return bankName != null && accountNumber != null && accountHolder != null;
	}
}
