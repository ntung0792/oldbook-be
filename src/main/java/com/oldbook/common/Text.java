package com.oldbook.common;

import java.text.Normalizer;
import java.util.Locale;

public final class Text {

	private Text() {
	}

	/**
	 * Removes spaces around the text and makes accents consistent, because some keyboards send "ế" as three
	 * characters. Returns null when nothing is left.
	 */
	public static String clean(String text) {
		return text == null || text.isBlank() ? null : Normalizer.normalize(text.strip(), Normalizer.Form.NFC);
	}

	/** "Nguyễn  Nhật Ánh" becomes "nguyen nhat anh". */
	public static String forSearch(String text) {
		return Normalizer.normalize(text, Normalizer.Form.NFD)
				.replaceAll("\\p{M}", "")
				.toLowerCase(Locale.ROOT)
				.replace('đ', 'd')
				// (?U) includes the special spaces in text that was copied from a website.
				.replaceAll("(?U)\\s+", " ")
				.strip();
	}
}
