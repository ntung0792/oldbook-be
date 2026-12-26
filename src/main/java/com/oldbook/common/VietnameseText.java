package com.oldbook.common;

import java.text.Normalizer;
import java.util.Locale;

/** Makes text comparable: lower case, no accents, single spaces, letters and digits only. */
public final class VietnameseText {

	private VietnameseText() {
	}

	public static String plain(String text) {
		if (text == null) {
			return "";
		}
		return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
				.replaceAll("\\p{M}+", "")
				.replace('đ', 'd')
				.replaceAll("[^\\p{L}\\p{N}]+", " ")
				.strip();
	}

	public static String slug(String text) {
		String slug = plain(text).replaceAll("[^a-z0-9]+", "-");
		return slug.length() <= 80 ? slug : slug.substring(0, 80).replaceAll("-[^-]*$", "");
	}
}
