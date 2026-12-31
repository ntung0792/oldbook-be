package com.oldbook.chat;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import com.oldbook.catalog.BookForSale;
import com.oldbook.common.Text;

/** Chooses the books that the AI reads for one question. */
final class BookChooser {

	/** With up to this many books for sale, the AI reads all of them. */
	static final int MOST = 100;

	/** Words that nearly every question contains. They say nothing about a book. */
	private static final Set<String> COMMON = Set.of("sach", "cuon", "quyen", "cho", "co", "khong", "ko", "k", "nao",
			"gi", "la", "va", "cua", "minh", "toi", "em", "ban", "shop", "tiem", "tim", "mua", "muon", "can", "ve",
			"duoc", "nay", "do", "thi", "voi", "nhe", "a", "oi", "gia", "bao", "nhieu", "con", "hay", "goi", "y", "mot",
			"nhung", "cac", "duoi", "tren", "tu", "den", "the");

	private BookChooser() {
	}

	/**
	 * @param books all books for sale, newest first
	 * @param shown books that this conversation already mentioned. They come first, so "cuốn nào rẻ hơn?" works.
	 * @param texts the question and the one before it
	 */
	static List<BookForSale> choose(List<BookForSale> books, Collection<Long> shown, List<String> texts) {
		if (books.size() <= MOST) {
			return books;
		}
		Set<String> searched = new LinkedHashSet<>();
		texts.forEach(text -> searched.addAll(wordsAndPairs(text)));
		Map<Long, Integer> points = new HashMap<>();
		for (BookForSale book : books) {
			points.put(book.id(), shown.contains(book.id()) ? Integer.MAX_VALUE : points(book, searched));
		}
		// Books with equal points stay in their order, so free places are filled with the newest books.
		return books.stream()
				.sorted(Comparator.comparing((BookForSale book) -> points.get(book.id())).reversed())
				.limit(MOST)
				.toList();
	}

	/** Two neighbouring words, such as "lich su", say more than each of them alone. */
	private static List<String> wordsAndPairs(String text) {
		List<String> words = List.of(words(text).split(" "));
		Stream<String> single = words.stream().filter(BookChooser::isUseful);
		Stream<String> pairs = Stream.iterate(1, i -> i < words.size(), i -> i + 1)
				.filter(i -> isUseful(words.get(i - 1)) && isUseful(words.get(i)))
				.map(i -> words.get(i - 1) + " " + words.get(i));
		return Stream.concat(single, pairs).toList();
	}

	private static boolean isUseful(String word) {
		return !word.isEmpty() && !COMMON.contains(word);
	}

	private static int points(BookForSale book, Set<String> searched) {
		String name = " " + words(book.title() + " " + book.author()) + " ";
		String rest = " " + words(Stream.of(book.category(), book.publisher(), book.description())
				.map(text -> text == null ? "" : text).reduce("", (a, b) -> a + " " + b)) + " ";
		int points = 0;
		for (String text : searched) {
			int weight = text.contains(" ") ? 3 : 1;
			if (name.contains(" " + text + " ")) {
				points += 3 * weight;
			}
			if (rest.contains(" " + text + " ")) {
				points += weight;
			}
		}
		return points;
	}

	/** Without accents, capitals and punctuation, and with one space between words. */
	static String words(String text) {
		return Text.forSearch(text).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
	}
}
