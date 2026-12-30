package com.oldbook.knowledge;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import com.oldbook.common.Text;
import com.oldbook.knowledge.SearchResult.Extreme;

/**
 * What fixed rules read from a question: price limits, "rẻ nhất" or "đắt nhất", and the words to search.
 *
 * @param words the useful words without accents
 * @param pairs useful words that are neighbours, such as "lich su". They say more than each of them alone, because most
 *     Vietnamese words have two syllables.
 * @param minPrice 0 without a limit
 * @param maxPrice the largest possible number without a limit
 * @param extreme null when the question does not ask for the cheapest or most expensive book
 */
record QuestionText(List<String> words, List<Pair> pairs, int minPrice, int maxPrice, Extreme extreme) {

	record Pair(String first, String second) {
	}

	/** Words that nearly every question contains. They say nothing about a book. */
	private static final Set<String> COMMON = Set.of("sach", "cuon", "quyen", "cho", "co", "khong", "ko", "k", "nao",
			"gi", "la", "va", "cua", "minh", "toi", "em", "ban", "shop", "tiem", "tim", "mua", "muon", "can", "ve",
			"duoc", "nay", "do", "thi", "voi", "nhe", "a", "oi", "gia", "bao", "nhieu", "con", "hay", "goi", "y", "mot",
			"nhung", "cac", "duoi", "tren", "tu", "den", "the",
			// Only refer to books that were mentioned before.
			"khac", "giong", "vay", "nua");

	/** Larger amounts are something else, for example "300 tr" for 300 pages. */
	private static final double HIGHEST_AMOUNT = 100_000_000;

	private static final String NUMBER = "(\\d{1,3}(?:[.,]\\d{3})+|\\d{1,9}(?:[.,]\\d{1,2})?)";
	private static final String THOUSAND = "k|nghin|ngan";
	private static final String MILLION = "trieu|tr";
	private static final String UNIT = "(?:\\s*(" + THOUSAND + "|" + MILLION + ")(?![\\p{L}\\p{N}]))?"
			+ "(\\s*(?:dong|vnd|d|₫)(?![\\p{L}\\p{N}]))?";
	private static final String AMOUNT = NUMBER + "(?![.,]?\\d)" + UNIT;

	/** The words before an amount. Longer ones come first, because "rẻ hơn" is the opposite of "hơn". */
	private static final Map<String, Integer> BELOW = Map.of("duoi", -1, "re hon", -1, "thap hon", -1, "it hon", -1,
			"khong qua", 0, "khong tren", 0, "khong hon", 0, "toi da", 0, "den", 0, "toi", 0);
	private static final Map<String, Integer> ABOVE = Map.of("tren", 1, "hon", 1, "cao hon", 1, "dat hon", 1,
			"mac hon", 1, "tu", 0, "khong duoi", 0, "it nhat", 0, "toi thieu", 0);

	private static final Pattern LIMIT = Pattern.compile("(?<![\\p{L}\\p{N}])(khong qua|khong tren|khong hon|khong duoi"
			+ "|re hon|thap hon|it hon|cao hon|dat hon|mac hon|toi da|toi thieu|it nhat|duoi|tren|hon|den|toi|tu)\\s+(?:gia\\s+)?"
			+ AMOUNT);
	private static final Pattern LIMIT_AFTER = Pattern.compile("(?<![\\p{L}\\p{N}.,])" + AMOUNT
			+ "\\s+(?:tro\\s+)?(xuong|lai|len)(?![\\p{L}\\p{N}])");
	/** "40 đến 50k" and "40k-50k" become "từ 40k đến 50k". */
	private static final Pattern RANGE = Pattern.compile("(?:(?<![\\p{L}\\p{N}])tu\\s+)?(?<![\\p{L}\\p{N}.,])" + AMOUNT
			+ "\\s*(?:-|–|den|toi)\\s*" + AMOUNT);

	/** Stands for a part that was understood. Cannot be in the question, because the character is removed from all texts. */
	private static final String REMOVED = "\0";

	private static final Pattern EXTREME = Pattern.compile(
			"(?<![\\p{L}\\p{N}])(?:(re|gia thap)|(dat|mac|gia cao)) nhat(?![\\p{L}\\p{N}])");

	/** Not among the common words, because "dat" and "hon" are also "đất" and "hôn". */
	private static final Pattern COMPARISON = Pattern.compile("(?<![\\p{L}\\p{N}])(?:re|dat|mac) hon(?![\\p{L}\\p{N}])");

	static QuestionText of(String question) {
		String text = Text.forSearch(question);
		text = RANGE.matcher(text).replaceAll(QuestionText::range);
		int min = 0;
		int max = Integer.MAX_VALUE;
		StringBuilder rest = new StringBuilder();
		Matcher limit = LIMIT.matcher(text);
		while (limit.find()) {
			Integer amount = amount(limit, 2);
			if (amount == null) {
				continue;
			}
			limit.appendReplacement(rest, REMOVED);
			String word = limit.group(1);
			if (BELOW.containsKey(word)) {
				max = Math.min(max, amount + BELOW.get(word));
			}
			else {
				min = Math.max(min, amount + ABOVE.get(word));
			}
		}
		text = limit.appendTail(rest).toString();

		rest = new StringBuilder();
		limit = LIMIT_AFTER.matcher(text);
		while (limit.find()) {
			Integer amount = amount(limit, 1);
			if (amount == null) {
				continue;
			}
			limit.appendReplacement(rest, REMOVED);
			if (limit.group(4).equals("len")) {
				min = Math.max(min, amount);
			}
			else {
				max = Math.min(max, amount);
			}
		}
		text = limit.appendTail(rest).toString();
		if (min > max) {
			// Probably not meant as prices.
			min = 0;
			max = Integer.MAX_VALUE;
		}

		Matcher extreme = EXTREME.matcher(text);
		Extreme order = !extreme.find() ? null : extreme.group(1) != null ? Extreme.CHEAPEST : Extreme.MOST_EXPENSIVE;
		text = COMPARISON.matcher(extreme.replaceAll(REMOVED)).replaceAll(REMOVED);
		// Words around a removed part are not neighbours.
		List<String> words = new ArrayList<>();
		List<Pair> pairs = new ArrayList<>();
		for (String part : text.split(REMOVED)) {
			String before = null;
			for (String word : split(Passage.words(part))) {
				String useful = COMMON.contains(word) ? null : word;
				if (useful != null) {
					words.add(useful);
					if (before != null) {
						pairs.add(new Pair(before, useful));
					}
				}
				before = useful;
			}
		}
		return new QuestionText(words.stream().distinct().toList(), pairs.stream().distinct().toList(), min, max, order);
	}

	boolean hasPriceLimit() {
		return minPrice > 0 || maxPrice < Integer.MAX_VALUE;
	}

	private static String range(MatchResult range) {
		String unit = range.group(2);
		if (unit == null && range.group(3) == null && range.group(5) != null) {
			// "từ 40 đến 50k"
			unit = range.group(5);
		}
		return Matcher.quoteReplacement("tu " + range.group(1) + text(unit) + text(range.group(3)) + " den "
				+ range.group(4) + text(range.group(5)) + text(range.group(6)));
	}

	private static String text(String part) {
		return part == null ? "" : " " + part.strip();
	}

	/** Null when it does not look like an amount of money, for example a year or an age. */
	private static Integer amount(Matcher matcher, int group) {
		String number = matcher.group(group);
		String unit = matcher.group(group + 1);
		boolean grouped = number.matches("\\d{1,3}([.,]\\d{3})+");
		double amount = Double.parseDouble(grouped ? number.replaceAll("[.,]", "") : number.replace(',', '.'));
		if (unit != null) {
			amount *= unit.matches(THOUSAND) ? 1_000 : 1_000_000;
		}
		else if (matcher.group(group + 2) == null && !grouped && amount < 10_000) {
			return null;
		}
		return amount > HIGHEST_AMOUNT ? null : (int) Math.round(amount);
	}

	/**
	 * Whether the complete name stands in the question. Accents can be missing in the question. Where it has some, they
	 * must fit, because without them "sơ đồ" would be "Số đỏ".
	 */
	static boolean contains(String question, String name) {
		List<String> asked = split(withAccents(question));
		List<String> searched = split(withAccents(name));
		return !searched.isEmpty() && IntStream.rangeClosed(0, asked.size() - searched.size())
				.anyMatch(start -> IntStream.range(0, searched.size())
						.allMatch(i -> fits(asked.get(start + i), searched.get(i))));
	}

	private static boolean fits(String asked, String searched) {
		return Text.forSearch(asked).equals(Text.forSearch(searched))
				&& (Text.forSearch(asked).equals(asked) || letters(asked).equals(letters(searched)));
	}

	/** The place of an accent does not matter, because "hòa" and "hoà" are the same word. */
	private static List<Integer> letters(String word) {
		return Normalizer.normalize(word, Normalizer.Form.NFD).codePoints().sorted().boxed().toList();
	}

	private static String withAccents(String text) {
		return Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT)
				.replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").strip();
	}

	static List<String> split(String words) {
		return words.isEmpty() ? List.of() : List.of(words.split(" "));
	}
}
