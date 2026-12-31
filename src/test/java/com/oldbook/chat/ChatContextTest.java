package com.oldbook.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import com.oldbook.catalog.BookCondition;
import com.oldbook.catalog.BookForSale;
import com.oldbook.chat.ChatContext.Context;
import com.oldbook.chat.ChatController.ChatInput;
import com.oldbook.chat.ChatController.Turn;
import com.oldbook.knowledge.SearchResult;
import com.oldbook.knowledge.SearchResult.Extreme;
import com.oldbook.knowledge.SearchResult.Mode;
import com.oldbook.store.BankDetails;
import com.oldbook.store.ChatProperties;
import com.oldbook.store.StoreSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** What the AI reads, and what is left out when the space is short. */
class ChatContextTest {

	private static final int TOKENS = 6_000;
	private static final int SMALLEST = 5_900;

	/** Longer than any real book. */
	private static BookForSale longBook(long id) {
		return new BookForSale(id, id + "t".repeat(195), "a".repeat(200), "c".repeat(100), BookCondition.WORN,
				"n".repeat(300), 99_999_999, 999, "p".repeat(200), 1999, "d".repeat(300));
	}

	private static BookForSale book(long id, String title, int price) {
		return new BookForSale(id, title, "Tác giả", "Văn học", BookCondition.GOOD, "Có tên chủ cũ", price, 1, null, null,
				null);
	}

	/** @param letter quotation marks need two characters in JSON */
	private static ChatInput longestConversation(String letter) {
		return new ChatInput("q".repeat(500), IntStream.range(0, 4).mapToObj(turn -> new Turn("h".repeat(500),
				letter.repeat(2_000), LongStream.range(0, 5).map(i -> 1_000_000 + turn * 5 + i).boxed().toList())).toList());
	}

	/** The longest of everything: 12 found books, 20 mentioned books, and long policies. */
	@ParameterizedTest
	@ValueSource(strings = { "a", "\"", "ế" })
	void staysWithinTheSpaceAndKeepsWhatMattersMost(String letter) {
		ChatInput input = longestConversation(letter);
		List<BookForSale> books = new ArrayList<>(LongStream.range(1, 13).mapToObj(ChatContextTest::longBook).toList());
		input.history().forEach(turn -> turn.bookIds().forEach(id -> books.add(longBook(id))));
		List<String> policies = IntStream.range(0, 6).mapToObj(i -> i + "x".repeat(999)).toList();
		List<Long> found = LongStream.range(1, 13).boxed().toList();

		Context read = build(SMALLEST, found, books, policies, input);
		// Everything except the fixed rules, headings and facts of the store.
		int fixed = build(SMALLEST, List.of(), List.of(), List.of(), new ChatInput("x", List.of())).instructions().length();
		int size = read.instructions().length() - fixed + read.messages().stream().mapToInt(m -> m.content().length()).sum();
		// Some headings only exist when there are books, and one sentence when there are none.
		assertThat(size).isLessThanOrEqualTo((int) (SMALLEST * 1.8) + 200);

		assertThat(read.messages()).hasSize(3);
		assertThat(read.messages().getLast().content()).isEqualTo("q".repeat(500));
		assertThat(read.messages().get(1).content()).contains("\",\"bookIds\":[1000015,1000016,1000017,1000018,1000019]");
		// The 5 best books completely, all 20 mentioned ones, and the best part of the policies.
		assertThat(read.books()).hasSizeBetween(25, 26).containsEntry("S1", 1L).containsEntry("S5", 5L)
				.containsValue(1_000_000L);
		assertThat(read.policies()).contains("C1").hasSizeLessThan(6);
		assertThat(read.leftOut()).isEqualTo(32 - read.books().size() + 6 - read.policies().size() + 3);
		assertThat(read.instructions()).contains("Đây chỉ là một phần chính sách").doesNotContain("thì tiệm chưa công bố.");
		assertThat(read.instructions().lines().filter(line -> line.startsWith("- [S"))).hasSize(read.books().size())
				.allMatch(line -> line.length() <= 600)
				.filteredOn(line -> line.contains("id 10000")).hasSize(20).allMatch(line -> line.length() <= 150);
	}

	/** Ollama is not asked when the text is too long for it. */
	@Test
	void theLongestTextFitsIntoTheContextOfOllama() {
		List<BookForSale> books = LongStream.range(1, 13).mapToObj(ChatContextTest::longBook).toList();
		Context read = build(TOKENS, books.stream().map(BookForSale::id).toList(), books,
				IntStream.range(0, 6).mapToObj(i -> i + "x".repeat(999)).toList(), longestConversation("a"));
		int length = read.instructions().length() + read.messages().stream().mapToInt(m -> m.content().length()).sum();
		assertThat(length).isLessThanOrEqualTo((int) ((8_192 - 1_000) * 2.2));
	}

	@Test
	void normallyContainsEverything() {
		List<BookForSale> books = LongStream.range(1, 15).mapToObj(id -> book(id, "Cuốn " + id, 50_000)).toList();
		Turn turn = new Turn("Gợi ý sách", "Hai cuốn này", List.of(2L, 14L));
		Context read = build(TOKENS, LongStream.range(1, 13).boxed().toList(), books, List.of("Giao hàng", "Đổi trả"),
				new ChatInput("Tình trạng cuốn đó thế nào?", List.of(turn, turn, turn, turn)));
		assertThat(read.leftOut()).isZero();
		assertThat(read.messages()).hasSize(9);
		assertThat(read.policies()).containsExactlyInAnyOrder("C1", "C2");
		// A mentioned book that was not found has its notes too, and is there only once.
		assertThat(read.books()).hasSize(13).containsEntry("S13", 14L);
		assertThat(read.instructions()).containsOnlyOnce("id 14 |").containsOnlyOnce("id 2 |")
				.containsPattern("\\[S13] id 14 \\| Cuốn 14 .* đã nhắc \\| ghi chú tình trạng: Có tên chủ cũ")
				.contains("[C1] Giao hàng", "[C2] Đổi trả").doesNotContain("Đây chỉ là một phần chính sách");
	}

	@Test
	void comparesAllMentionedBooks() {
		List<BookForSale> books = List.of(book(1, "Rẻ", 10_000), book(2, "Cũng rẻ", 10_000), book(3, "Đắt", 90_000),
				book(4, "Rẻ hơn, nhưng chưa nhắc", 5_000));
		Context read = build(TOKENS, List.of(4L), books, List.of(), new ChatInput("Cuốn nào rẻ nhất?",
				List.of(new Turn("a", "b", List.of(3L, 1L)), new Turn("c", "d", List.of(2L)))));
		assertThat(read.instructions()).contains("- Rẻ nhất trong những cuốn đã nhắc: Rẻ, Cũng rẻ, 10.000 ₫",
				"- Đắt nhất trong những cuốn đã nhắc: Đắt, 90.000 ₫");
	}

	@Test
	void namesTheCheapestOrMostExpensiveOfTheStore() {
		List<BookForSale> books = List.of(book(1, "Đắt", 90_000), book(2, "Rẻ", 10_000));
		ChatInput input = new ChatInput("Cuốn đắt nhất?", List.of());
		assertThat(build(TOKENS, List.of(1L, 2L), books, List.of(), input, Extreme.MOST_EXPENSIVE).instructions())
				.contains("- Đắt nhất trong toàn tiệm, đã so sánh tất cả sách: Đắt, 90.000 ₫");
		assertThat(build(TOKENS, List.of(1L, 2L), books, List.of(), input).instructions()).doesNotContain("đã so sánh");
	}

	@Test
	void namesAtMostThreeOfManyBooksWithTheSamePrice() {
		List<BookForSale> books = LongStream.rangeClosed(1, 5).mapToObj(id -> book(id, "Cuốn " + id, 10_000)).toList();
		Context read = build(TOKENS, List.of(), books, List.of(),
				new ChatInput("a", List.of(new Turn("a", "b", List.of(1L, 2L, 3L, 4L, 5L)))));
		assertThat(read.instructions()).contains("đã nhắc: Cuốn 1, Cuốn 2, Cuốn 3 và 2 cuốn khác, 10.000 ₫");
	}

	/** A missing part must not look like a topic without a policy. */
	@Test
	void doesNotCallAPolicyMissingWhenItsTextWasNotFound() {
		Context read = build(TOKENS, List.of(), List.of(), List.of(), new ChatInput("Có đổi trả không?", List.of()));
		assertThat(read.instructions()).contains("Đây chỉ là một phần chính sách").doesNotContain("Đổi trả: chưa công bố");
	}

	private static Context build(int tokens, List<Long> found, List<BookForSale> books, List<String> policies,
			ChatInput input) {
		return build(tokens, found, books, policies, input, null);
	}

	private static Context build(int tokens, List<Long> found, List<BookForSale> books, List<String> policies,
			ChatInput input, Extreme first) {
		StoreSettings store = new StoreSettings("Tiệm", "12 Đường Mẫu, Hà Nội", "0900 000 000", "lienhe@example.com", 30_000,
				500_000, new BankDetails(null, null, null, null), "Đổi trả, giao hàng, sách hỏng.");
		return new ChatContext(new ChatProperties(List.of(), Duration.ofSeconds(1), tokens,
				service(), service(), new ChatProperties.Ollama("", "", 0, null)), new JsonMapper())
				.build(store, 1_000, new SearchResult(Mode.HYBRID, null, found, policies, first), books, input);
	}

	private static ChatProperties.Service service() {
		return new ChatProperties.Service("", "", "", null);
	}
}
