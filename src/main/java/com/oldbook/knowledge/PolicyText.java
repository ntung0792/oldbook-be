package com.oldbook.knowledge;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.oldbook.common.Text;

/**
 * Splits the policies of the store into topics, because each topic answers another question. The owner writes them as
 * plain text, so headings are recognized by how they look: "B. Đổi trả", "2) Thời hạn", or a short first line of a
 * paragraph. A line that is wrongly taken for a heading only makes a topic shorter. No text is ever lost.
 */
final class PolicyText {

	/** With its headings. */
	private static final int LONGEST_TOPIC = 1_000;
	private static final int LONGEST_HEADING = 100;

	private static final Pattern NUMBERED =
			Pattern.compile("(?:(?<roman>[IVX]+)|(?<letter>\\p{Lu})|(?<number>\\d{1,2}(?:\\.\\d{1,2}){0,2}))[.)]\\s+\\S.*");
	private static final Pattern LIST_ITEM = Pattern.compile("[-–—•*+].*");
	private static final Pattern END_OF_SENTENCE = Pattern.compile(".*[.,;!?…]");

	/** Headings of the same kind follow each other. Another kind below a heading belongs to it. */
	private static final class Heading {

		private final String kind;
		private final String text;
		private boolean used;

		Heading(String kind, String text) {
			this.kind = kind;
			this.text = text;
		}
	}

	private final List<String> lines;
	private final List<Heading> headings = new ArrayList<>();
	private final List<String> body = new ArrayList<>();
	private final List<Passage> passages = new ArrayList<>();

	private PolicyText(String policies) {
		lines = policies.lines().map(String::strip).toList();
	}

	/** @param policies can be missing */
	static List<Passage> passages(String policies) {
		String text = Text.clean(policies);
		return text == null ? List.of() : new PolicyText(text).split();
	}

	private List<Passage> split() {
		for (int i = 0; i < lines.size(); i++) {
			String kind = headingKind(i);
			if (kind == null) {
				body.add(lines.get(i));
			}
			else {
				finishTopic();
				startTopic(new Heading(kind, lines.get(i)));
			}
		}
		finishTopic();
		closeHeadings(0);
		return passages;
	}

	private void startTopic(Heading heading) {
		for (int i = 0; i < headings.size(); i++) {
			if (headings.get(i).kind.equals(heading.kind)) {
				closeHeadings(i);
			}
		}
		headings.add(heading);
	}

	/** A heading with nothing below it still says something. */
	private void closeHeadings(int from) {
		if (from < headings.size() && !headings.getLast().used) {
			addPassages("");
		}
		headings.subList(from, headings.size()).clear();
	}

	private void finishTopic() {
		String text = String.join("\n", body).strip();
		body.clear();
		if (!text.isEmpty()) {
			addPassages(text);
		}
	}

	private void addPassages(String text) {
		headings.forEach(heading -> heading.used = true);
		String title = String.join("\n", headings.stream().map(heading -> heading.text).toList());
		if (text.isEmpty()) {
			passages.add(new Passage(title, title, ""));
			return;
		}
		String start = title.isEmpty() ? "" : title + "\n";
		for (String part : Splitter.split(text, LONGEST_TOPIC - start.length())) {
			passages.add(new Passage(start + part, title, part));
		}
	}

	/** Null when this line is not a heading. */
	private String headingKind(int index) {
		String line = lines.get(index);
		if (line.isEmpty() || line.length() > LONGEST_HEADING || LIST_ITEM.matcher(line).matches()
				|| END_OF_SENTENCE.matcher(line).matches()) {
			return null;
		}
		String numbering = numbering(line);
		if (numbering != null) {
			// "1. Sách ướt" directly before or after "2. Sách rách" is a list.
			boolean list = numbering.equals(numbering(lineAt(index - 1)))
					|| numbering.equals(numbering(lineAt(index + 1)));
			return list ? null : numbering;
		}
		boolean startsParagraph = lineAt(index - 1).isEmpty() && !lineAt(index + 1).isEmpty();
		return startsParagraph ? "plain" : null;
	}

	/** Empty before the first and after the last line. */
	private String lineAt(int index) {
		return index >= 0 && index < lines.size() ? lines.get(index) : "";
	}

	/** Null without a number. "1." and "1.1." are different kinds. */
	private static String numbering(String line) {
		Matcher matcher = NUMBERED.matcher(line);
		if (!matcher.matches()) {
			return null;
		}
		if (matcher.group("number") != null) {
			return "number" + matcher.group("number").split("\\.").length;
		}
		return matcher.group("roman") != null ? "roman" : "letter";
	}
}
