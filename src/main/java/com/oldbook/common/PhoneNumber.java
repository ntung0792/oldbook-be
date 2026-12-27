package com.oldbook.common;

/** Vietnamese mobile numbers, stored as ten digits such as 0900000123. */
public final class PhoneNumber {

	public static final String PATTERN = "0[35789]\\d{8}";

	private PhoneNumber() {
	}

	/** "+84 900.000.123" becomes "0900000123". Anything else that is not a phone number stays invalid. */
	public static String normalize(String entered) {
		// (?U) includes the special spaces in text that was copied from a website.
		return entered.replaceAll("(?U)[\\s.]", "").replaceFirst("^\\+84", "0");
	}
}
