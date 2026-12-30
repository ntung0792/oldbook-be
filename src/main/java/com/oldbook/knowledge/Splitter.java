package com.oldbook.knowledge;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Splits long texts at the end of a sentence. */
final class Splitter {

	/** A line, or a sentence with its closing quotation mark or bracket. */
	private static final Pattern SENTENCE_END = Pattern.compile("\\n|[.!?…][\"”’»)]*(?=\\s)");

	private Splitter() {
	}

	/** No part is longer than the limit. Only spaces and empty lines between the parts are left out. */
	static List<String> split(String text, int limit) {
		List<String> parts = new ArrayList<>();
		String rest = text.strip();
		while (rest.length() > limit) {
			int end = end(rest, limit);
			parts.add(rest.substring(0, end).strip());
			rest = rest.substring(end).strip();
		}
		if (!rest.isEmpty()) {
			parts.add(rest);
		}
		return parts;
	}

	private static int end(String text, int limit) {
		int end = 0;
		// One more character shows whether a space follows the last sentence.
		Matcher sentence = SENTENCE_END.matcher(text.substring(0, limit + 1));
		while (sentence.find() && sentence.end() <= limit) {
			end = sentence.end();
		}
		if (end > 0) {
			return end;
		}
		// A sentence longer than the limit is split between two words, and an endless word anywhere.
		int space = text.lastIndexOf(' ', limit);
		if (space > 0) {
			return space;
		}
		return Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit;
	}
}
