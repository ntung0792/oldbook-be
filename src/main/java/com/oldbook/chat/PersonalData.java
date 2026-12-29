package com.oldbook.chat;

import java.util.regex.Pattern;

/** Hides phone numbers and email addresses before a text leaves the store. Names cannot be recognized reliably. */
final class PersonalData {

	private static final String HIDDEN = "[đã ẩn]";
	/** Vietnamese numbers, also with spaces, dots or dashes. Prices do not start with 0. */
	private static final Pattern PHONE = Pattern.compile("(?<!\\d)(\\+?\\(?84\\)?|0)([ .-]?\\d){8,10}(?!\\d)");
	private static final Pattern EMAIL = Pattern.compile("[^\\s@,;:<>()]+@[^\\s@,;:<>()]+");

	private PersonalData() {
	}

	static String hide(String text) {
		return PHONE.matcher(EMAIL.matcher(text).replaceAll(HIDDEN)).replaceAll(HIDDEN);
	}
}
