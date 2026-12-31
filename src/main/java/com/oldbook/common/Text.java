package com.oldbook.common;

import java.text.Normalizer;
import java.util.Locale;

public final class Text {

	/** PostgreSQL cannot store or compare this character. */
	private static final String ZERO = "\0";

	private Text() {
	}

	/**
	 * Removes spaces around the text and makes accents consistent, because some keyboards send "ế" as three
	 * characters. Returns null when nothing is left.
	 */
	public static String clean(String text) {
		String cleaned = text == null ? "" : strip(text.replace(ZERO, ""));
		return cleaned.isEmpty() ? null : Normalizer.normalize(cleaned, Normalizer.Form.NFC);
	}

	/** Unlike String.strip, also removes the special spaces in text that was copied from a website. */
	private static String strip(String text) {
		int start = 0;
		int end = text.length();
		while (start < end && isSpace(text.charAt(start))) {
			start++;
		}
		while (start < end && isSpace(text.charAt(end - 1))) {
			end--;
		}
		return text.substring(start, end);
	}

	private static boolean isSpace(char character) {
		return Character.isWhitespace(character) || Character.isSpaceChar(character);
	}

	/** "Nguyễn  Nhật Ánh" becomes "nguyen nhat anh". */
	public static String forSearch(String text) {
		return Normalizer.normalize(text.replace(ZERO, ""), Normalizer.Form.NFD)
				.replaceAll("\\p{M}", "")
				.toLowerCase(Locale.ROOT)
				.replace('đ', 'd')
				// (?U) includes the special spaces in text that was copied from a website.
				.replaceAll("(?U)\\s+", " ")
				.strip();
	}

	/** At most this many characters, with "…" where something is missing. */
	public static String shorten(String text, int longest) {
		if (text.length() <= longest) {
			return text;
		}
		// An emoji consists of two characters that must stay together.
		int end = longest > 1 && Character.isHighSurrogate(text.charAt(longest - 2)) ? longest - 2 : longest - 1;
		return text.substring(0, end) + "…";
	}

	/** Only words without accents and capitals, with one space between them. */
	public static String words(String text) {
		return forSearch(text).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
	}

	/** For "like ... escape '!'": finds the text anywhere. Its own %, _ and ! have no special meaning. */
	public static String searchPattern(String text) {
		return "%" + forSearch(text).replaceAll("([!%_])", "!$1") + "%";
	}
}
