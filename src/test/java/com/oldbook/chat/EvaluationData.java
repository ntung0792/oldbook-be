package com.oldbook.chat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.oldbook.catalog.BookCondition;
import com.oldbook.catalog.BookForSale;
import com.oldbook.store.BankDetails;
import com.oldbook.store.StoreSettings;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** The books, questions and right results of the search evaluation. See src/test/resources/evaluation/README.md. */
public final class EvaluationData {

	/** The first is the evaluation of quality, the others show how the search behaves with more books. */
	public static final List<Integer> SIZES = List.of(34, 500, 2_000, 5_000);
	static final int SMALL = SIZES.getFirst();

	public enum Kind {
		EXACT, NO_ACCENTS, MEANING, PRICE, EXTREME, POLICY, FOLLOW_UP, NOTHING, TOPIC
	}

	public record TestBook(String title, String author, String category, BookCondition condition, String conditionNotes,
			int price, int quantity, boolean visible, String publisher, Integer publishedYear, String description) {

		String name() {
			return title + " / " + author;
		}

		boolean isForSale() {
			return visible && quantity > 0;
		}
	}

	/**
	 * @param right titles of all books that fit
	 * @param rightInLarger more of them, which are only in the larger catalogues
	 * @param onlySmall in the larger catalogues too many other books fit
	 * @param onlyLarger the 34 books do not have it
	 * @param policy words of the part of the policies that answers it
	 * @param earlier the question before this one
	 * @param shown titles of the books in the answer to the earlier question
	 */
	public record Question(int id, Kind kind, String question, List<String> right, List<String> rightInLarger,
			boolean onlySmall, boolean onlyLarger, String policy, String earlier, List<String> shown) {

		public Question {
			right = right == null ? List.of() : right;
			rightInLarger = rightInLarger == null ? List.of() : rightInLarger;
			shown = shown == null ? List.of() : shown;
		}

		boolean isFor(int size) {
			return size == SMALL ? !onlyLarger : !onlySmall;
		}
	}

	/** Whether a book fits a topic. Decided by its title, author, category and description. */
	record Mark(int question, String book, boolean fits) {
	}

	private static final JsonMapper JSON =
			JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();

	public static final List<TestBook> BOOKS = books();
	public static final List<Question> QUESTIONS = List.of(read("evaluation/questions.json", Question[].class));
	static final List<Mark> MARKS = List.of(read("evaluation/marks.json", Mark[].class));
	public static final String POLICIES = text("evaluation/policies.txt");

	static final StoreSettings STORE = new StoreSettings("Tiệm", "12 Đường Mẫu, Hà Nội", "0900 000 000",
			"lienhe@example.com", 30_000, 500_000, new BankDetails(null, null, null, null), POLICIES);

	private EvaluationData() {
	}

	/** The same in each catalogue. Like in the store, the first sample book is the newest of the 34. */
	public static long id(TestBook book) {
		int line = BOOKS.indexOf(book) + 1;
		return line <= SMALL ? SMALL + 1 - line : line;
	}

	/** What the server reads from the database: the books that can be bought, newest first. */
	static List<BookForSale> forSale(int size) {
		List<BookForSale> found = new ArrayList<>();
		for (int i = 0; i < size; i++) {
			TestBook book = BOOKS.get(i);
			if (book.isForSale()) {
				found.add(new BookForSale(i < SMALL ? SMALL - i : i + 1, book.title(), book.author(), book.category(),
						book.condition(), shorten(book.conditionNotes()), book.price(), book.quantity(),
						book.publisher(), book.publishedYear(), shorten(book.description())));
			}
		}
		found.sort(Comparator.comparingLong(BookForSale::id).reversed());
		return found;
	}

	private static String shorten(String text) {
		return text == null || text.length() <= 300 ? text : text.substring(0, 300);
	}

	private static List<TestBook> books() {
		List<TestBook> books = new ArrayList<>(List.of(read("sample/books.json", TestBook[].class)));
		books.addAll(List.of(read("evaluation/works.json", TestBook[].class)));
		return List.copyOf(books);
	}

	private static <T> T read(String file, Class<T> type) {
		return JSON.readValue(text(file), type);
	}

	private static String text(String file) {
		try {
			return new ClassPathResource(file).getContentAsString(StandardCharsets.UTF_8);
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
