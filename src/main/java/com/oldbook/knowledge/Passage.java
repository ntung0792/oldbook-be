package com.oldbook.knowledge;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import com.oldbook.common.Text;

/**
 * The text of one document.
 *
 * @param content the text for the AI, complete
 * @param mainText what counts more when words are searched: title and author, or the heading
 * @param otherText the rest of what can be searched
 */
record Passage(String content, String mainText, String otherText) {

	/** Raise this number when the words are made differently, so all documents are made again. */
	private static final String FORMAT = "1";

	/** Changes when anything in this document changes. */
	String hash() {
		String all = String.join("\0", FORMAT, content, mainText, otherText);
		try {
			return HexFormat.of()
					.formatHex(MessageDigest.getInstance("SHA-256").digest(all.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * Only words without accents. PostgreSQL would read "đổi/trả" as the name of a file and "a.vn" as an address, so
	 * everything between words becomes a space.
	 */
	static String words(String text) {
		return Text.forSearch(text).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
	}
}
