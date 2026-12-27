package com.oldbook.customer;

import java.util.Locale;

import com.oldbook.common.RandomCode;

/** A password that the owner reads out on the phone, such as K7QM-4XTR-9WHD. */
final class TemporaryPassword {

	private TemporaryPassword() {
	}

	static String create() {
		return String.join("-", RandomCode.create(4), RandomCode.create(4), RandomCode.create(4));
	}

	/** Customers type what they hear, so small letters and missing hyphens are fine. */
	static String normalize(String entered) {
		// (?U) includes the special spaces in text that was copied from a website.
		return entered.replaceAll("(?U)[\\s-]", "").toUpperCase(Locale.ROOT);
	}
}
