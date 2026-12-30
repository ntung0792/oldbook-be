package com.oldbook.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.oldbook.IntegrationTest;
import com.oldbook.common.Text;
import com.oldbook.knowledge.SearchResult.Extreme;
import com.oldbook.knowledge.SearchResult.Mode;
import com.oldbook.knowledge.SearchResult.Reason;
import com.oldbook.store.ChatProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** The vectors of the fake service have no meaning, so the tests that need one choose the texts with equal vectors. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class KnowledgeSearchTest {

	private static final FakeEmbeddingService SERVICE = new FakeEmbeddingService();

	@DynamicPropertySource
	static void settings(DynamicPropertyRegistry registry) {
		registry.add("embedding.provider", () -> "openai");
		registry.add("embedding.timeout", () -> "500ms");
		registry.add("embedding.check-every", () -> "1h");
		registry.add("chat.openai.key", () -> "test-ai-key");
		registry.add("chat.openai.url", () -> SERVICE.url() + "/v1");
	}

	@Autowired
	JdbcClient jdbc;

	@MockitoSpyBean
	SearchQueries queries;

	@Autowired
	Embeddings embeddings;

	@Autowired
	EmbeddingQueue queue;

	@Autowired
	KnowledgeDocuments documents;

	@Autowired
	KnowledgeSearch search;

	@Autowired
	SearchProperties limits;

	private long novels;
	private long science;

	@BeforeEach
	void prepare() {
		SERVICE.reset();
		empty();
		novels = category("Văn học");
		science = category("Khoa học");
	}

	@AfterEach
	void empty() {
		for (String table : List.of("book", "category", "knowledge_document")) {
			jdbc.sql("DELETE FROM " + table).update();
		}
		jdbc.sql("UPDATE store_setting SET policies = NULL").update();
	}

	// What is found

	@Test
	void findsByWordsAndByMeaning() {
		long byWord = add("Tắt đèn", "Ngô Tất Tố", novels, 50_000, "Làng quê thời thuế thân.");
		long byMeaning = add("Vũ trụ", "Carl Sagan", science, 50_000, "Các vì sao.");
		sameVector("Cuốn nào về làng quê?", byMeaning);
		SearchResult result = search.find("Cuốn nào về làng quê?", null);
		assertThat(result.how()).isEqualTo(Mode.HYBRID);
		assertThat(result.reason()).isNull();
		// Both are found by meaning, because there are only two. Only one is found by words too.
		assertThat(result.books()).containsExactlyInAnyOrder(byWord, byMeaning);
		assertThat(queries.booksByWords(QuestionText.of("làng quê"), QuestionText.of(""))).containsExactly(byWord);
		assertThat(queries.booksByMeaning(embeddings.ofQuestion(List.of("Cuốn nào về làng quê?")), embeddings.modelId(),
				QuestionText.of("")).getFirst()).isEqualTo(byMeaning);
	}

	@Test
	void findsOnlyBooksThatCanBeBoughtWithinThePrice() {
		long fits = add("Vũ trụ", "Carl Sagan", science, 60_000, null);
		add("Vũ trụ", "Bản đắt", science, 60_001, null);
		long hidden = add("Vũ trụ", "Bản ẩn", science, 50_000, null);
		jdbc.sql("UPDATE book SET visible = false WHERE id = :id").param("id", hidden).update();
		long sold = add("Vũ trụ", "Bản hết", science, 50_000, null);
		jdbc.sql("UPDATE book SET quantity = 0 WHERE id = :id").param("id", sold).update();
		giveVectors();
		assertThat(find("Vũ trụ không quá 60.000đ")).containsExactly(fits);
		assertThat(find("Cuốn Vũ trụ rẻ nhất không quá 60k")).containsExactly(fits);
		assertThat(find("Sách khoa học rẻ nhất không quá 60k")).containsExactly(fits);

		// No text changes, so nothing has to be made again.
		jdbc.sql("UPDATE book SET price = 70000 WHERE id = :id").param("id", fits).update();
		jdbc.sql("UPDATE book SET quantity = 1 WHERE id = :id").param("id", sold).update();
		assertThat(find("Vũ trụ không quá 60.000đ")).containsExactly(sold);
	}

	@Test
	void anEmptyResultIsNoFailure() {
		add("Vũ trụ", "Carl Sagan", science, 60_000, null);
		giveVectors();
		SearchResult result = search.find("Sách dưới 10.000đ", null);
		assertThat(result.how()).isEqualTo(Mode.HYBRID);
		assertThat(result.books()).isEmpty();
		assertThat(result.policies()).isEmpty();
	}

	@Test
	void answersCheapestAndMostExpensiveByPrice() {
		List<Long> added = new ArrayList<>();
		for (int i = 1; i <= 30; i++) {
			added.add(add("Truyện số " + i, "Tác giả " + i, novels, i * 1_000, null));
		}
		long cheapScience = add("Vũ trụ", "Carl Sagan", science, 90_000, null);
		long dearScience = add("Nguồn gốc các loài", "Charles Darwin", science, 95_000, null);
		giveVectors();
		assertThat(find("Cuốn nào rẻ nhất?")).startsWith(added.subList(0, 5).toArray(Long[]::new)).hasSize(12);
		assertThat(find("cuon nao dat nhat")).startsWith(dearScience, cheapScience, added.get(29));
		assertThat(find("Sách khoa học nào rẻ nhất?")).startsWith(cheapScience, dearScience);
		assertThat(find("Cuốn đắt nhất dưới 20k")).startsWith(added.get(18), added.get(17));
		// Only these answers are true for the whole store.
		assertThat(search.find("Cuốn nào rẻ nhất?", null).first()).isEqualTo(Extreme.CHEAPEST);
		assertThat(search.find("cuon nao dat nhat", null).first()).isEqualTo(Extreme.MOST_EXPENSIVE);
		for (String question : List.of("Sách khoa học nào rẻ nhất?", "Cuốn đắt nhất dưới 20k", "Vũ trụ rẻ nhất", "Truyện hay")) {
			assertThat(search.find(question, null).first()).as(question).isNull();
		}
	}

	@Test
	void findsTheCheapestBookOfANamedAuthor() {
		long dear = add("Mắt biếc", "Nguyễn Nhật Ánh", novels, 80_000, null);
		long cheap = add("Kính vạn hoa", "Nguyễn Nhật Ánh", novels, 40_000, null);
		add("Số đỏ", "Vũ Trọng Phụng", novels, 1_000, null);
		giveVectors();
		assertThat(find("Cuốn rẻ nhất của Nguyễn Nhật Ánh")).startsWith(cheap, dear);
	}

	@Test
	void putsExactNamesFirst() {
		long title = add("Nguyễn Du", "Người khác", novels, 50_000, null);
		long author = add("Truyện Kiều", "Nguyễn Du", novels, 50_000, null);
		for (int i = 0; i < 20; i++) {
			add("Nguyễn Trãi và Nguyễn Khuyến " + i, "Du Tử Lê", novels, 50_000, "Nguyễn Du, Nguyễn Du, Nguyễn Du.");
		}
		giveVectors();
		assertThat(find("Tiệm có sách của Nguyễn Du không?")).startsWith(title, author).hasSize(12);
		assertThat(find("sach cua nguyen du")).startsWith(title, author);
	}

	@Test
	void keepsPlacesForOthersWhenAnAuthorHasManyBooks() {
		for (int i = 0; i < 15; i++) {
			add("Truyện " + i, "Nguyễn Nhật Ánh", novels, 50_000, null);
		}
		long other = add("Tình bạn", "Người khác", novels, 50_000, "Nhật ký tình bạn");
		giveVectors();
		assertThat(find("Sách của Nguyễn Nhật Ánh về tình bạn")).hasSize(12).contains(other);
	}

	/** "lịch" and "sử" are also parts of many other words. */
	@Test
	void prefersNeighboursToSingleWords() {
		long fits = add("Việt Nam", "Trần Trọng Kim", novels, 50_000, "Một cuốn lịch sử.");
		add("Khác", "Người khác", novels, 50_000, "Sử dụng lịch để bàn, lịch treo tường và lịch bỏ túi.");
		add("Khác nữa", "Người khác", novels, 50_000, "Sử dụng lịch.");
		assertThat(queries.booksByWords(QuestionText.of("Sách lịch sử"), QuestionText.of(""))).hasSize(3).startsWith(fits);
	}

	@Test
	void doesNotTakeOtherAccentsForAName() {
		long novel = add("Số đỏ", "Vũ Trọng Phụng", novels, 50_000, null);
		assertThat(queries.booksByName("Có sách về sơ đồ không?", QuestionText.of(""))).hasSize(1);
		long other = add("Vẽ sơ đồ", "Người khác", science, 50_000, null);
		add("Sơ đồ, sơ đồ, sơ đồ", "Người khác", science, 50_000, null);
		giveVectors();
		assertThat(find("Vẽ sơ đồ thế nào?").getFirst()).isEqualTo(other);
		assertThat(find("so do con khong").getFirst()).isEqualTo(novel);
	}

	/** The database compares names with its own functions, and they must see the same words as the server. */
	@ParameterizedTest
	@ValueSource(strings = { "Đất rừng phương Nam", "Tôi tài giỏi, bạn cũng thế!", "Những ngã tư & những cột đèn",
			"1Q84 – Tập 1", "Les Misérables (Những người khốn khổ)", "Đường xưa mây trắng", "ỨỪỬỮỰ Ỳ Ỷ ỸỴ", "Être et Café",
			"C++ / Java: 10 bài" })
	void findsNamesOfAllForms(String title) {
		long id = add(title, "X", novels, 50_000, null);
		add("Vợ nhặt", "Kim Lân", novels, 50_000, null);
		for (String question : List.of("Shop có " + title + " không?", Text.forSearch(title), title.toUpperCase())) {
			assertThat(queries.booksByName(question, QuestionText.of(""))).as(question)
					.extracting(SearchQueries.NamedBook::id).containsExactly(id);
		}
	}

	@Test
	void showsABookWithSeveralTextsOnceAndEachOfferOfATitle() {
		String description = "Một câu dài về làng quê và mùa gặt. ".repeat(130);
		long first = add("Tắt đèn", "Ngô Tất Tố", novels, 50_000, description);
		long second = add("Tắt đèn", "Ngô Tất Tố", novels, 30_000, description);
		assertThat(jdbc.sql("SELECT count(*) FROM knowledge_document").query(Integer.class).single()).isGreaterThan(4);
		giveVectors();
		assertThat(find("Tắt đèn, chuyện làng quê")).containsExactlyInAnyOrder(first, second);
	}

	@Test
	void findsAtMostThreePartsOfThePoliciesAndKeepsTheirPlacesApart() {
		jdbc.sql("UPDATE store_setting SET policies = :text").param("text", """
				1. Giao hàng
				Giao trong 3 ngày.

				2. Đổi trả
				Sách lỗi được đổi.

				3. Thanh toán
				Tiền mặt khi nhận sách.

				4. Thông tin cá nhân
				Không đưa cho người khác.
				""").update();
		documents.updatePolicies();
		for (int i = 0; i < 20; i++) {
			add("Đổi trả " + i, "Đổi trả", novels, 50_000, "Đổi trả, đổi trả.");
		}
		giveVectors();
		SearchResult result = search.find("Sách lỗi có đổi trả được không?", null);
		assertThat(result.policies()).hasSize(4).first().asString().contains("Sách lỗi được đổi");
		assertThat(result.books()).hasSize(12);
	}

	@Test
	void usesTheEarlierQuestionToo() {
		long known = add("Tắt đèn", "Ngô Tất Tố", novels, 50_000, null);
		long similar = add("Bước đường cùng", "Nguyễn Công Hoan", novels, 50_000, null);
		for (int i = 0; i < 40; i++) {
			add("Khác " + i, "Người khác", science, 50_000, null);
		}
		sameVector("Có Tắt đèn không?\nCòn cuốn nào không?", similar);
		assertThat(search.find("Còn cuốn nào không?", "Có Tắt đèn không?").books()).contains(known).first().isIn(known, similar);
		assertThat(search.find("Còn cuốn nào không?", "Có Tắt đèn không?").books()).contains(similar);
		assertThat(SERVICE.requests.getLast())
				.containsExactly("Còn cuốn nào không?", "Có Tắt đèn không?\nCòn cuốn nào không?");
	}

	@Test
	void neverSendsPhoneNumbersOrEmailAddresses() {
		add("Vũ trụ", "Carl Sagan", science, 60_000, null);
		giveVectors();
		search.find("Gọi mình 0901 234 567", "Email của mình là khach@example.com");
		assertThat(String.join(" ", SERVICE.requests.getLast())).contains("Gọi mình").doesNotContain("234", "khach@");
	}

	@ParameterizedTest
	@ValueSource(strings = { "'; DROP TABLE book; --", "a & b | !c <-> (d)", "\\ ' \" % _", "?", "\0", "😀😀 😀", ":min :max" })
	void acceptsAnyText(String question) {
		add("Vũ trụ", "Carl Sagan", science, 60_000, null);
		giveVectors();
		assertThat(search.find(question, question).how()).isEqualTo(Mode.HYBRID);
	}

	/** No rule depends on the number of books, and no query reads all of them. */
	@ParameterizedTest
	@ValueSource(ints = { 30, 3_000 })
	void isLimitedWithAnyNumberOfBooks(int books) {
		jdbc.sql("""
				INSERT INTO book (title, author, category_id, condition, price, quantity, visible, search_text)
				SELECT 'Truyện hay ' || i, 'Nguyễn Văn Tám', :category, 'GOOD', 1000 + i, 1, true, ''
				FROM generate_series(1, :books) i""").param("category", novels).param("books", books).update();
		documents.updateBooks(jdbc.sql("SELECT id FROM book").query(Long.class).list());
		giveOneVectorToAll();
		List<Integer> rows = new ArrayList<>();
		SearchQueries counted = Mockito.mock(SearchQueries.class, call -> {
			Object result = call.getMethod().invoke(queries, call.getArguments());
			if (result instanceof Collection<?> list) {
				rows.add(list.size());
			}
			return result;
		});
		KnowledgeSearch limited = new KnowledgeSearch(counted, embeddings, limits, new SimpleMeterRegistry());
		for (String question : List.of("Truyện hay của Nguyễn Văn Tám", "Truyện rẻ nhất", "Truyện hay")) {
			SearchResult result = limited.find(question, null);
			assertThat(result.how()).isEqualTo(Mode.HYBRID);
			assertThat(result.books()).hasSize(12);
		}
		assertThat(rows).isNotEmpty().allMatch(number -> number <= SearchQueries.MOST_NAMES);
		assertThat(find("Truyện hay 7 của Nguyễn Văn Tám").getFirst())
				.isEqualTo(jdbc.sql("SELECT id FROM book WHERE title = 'Truyện hay 7'").query(Long.class).single());
	}

	// Words go on alone

	@Test
	void saysThatItUsedOnlyWordsWithoutAProvider(CapturedOutput output) {
		long id = add("Vũ trụ", "Carl Sagan", science, 60_000, null);
		ChatProperties.Service none = new ChatProperties.Service("", "m", "http://none", Duration.ofSeconds(1));
		Embeddings off = new Embeddings(new EmbeddingProperties("", "", null, null), new ChatProperties(List.of(),
				Duration.ofSeconds(1), 6_000, none, none, new ChatProperties.Ollama("", "m", 8_192, Duration.ofSeconds(1))));
		SearchResult result = new KnowledgeSearch(queries, off, limits, new SimpleMeterRegistry()).find("Vũ trụ", null);
		assertWordsOnly(result, Reason.OFF, id);
		assertThat(output).doesNotContain("Search by words only");
	}

	@Test
	void goesOnWithWordsWhenTheServiceFails(CapturedOutput output) {
		long id = add("Vũ trụ", "Carl Sagan", science, 60_000, null);
		giveVectors();
		SERVICE.behavior = texts -> 500;
		assertWordsOnly(search.find("Vũ trụ bí mật", null), Reason.SERVICE, id);
		assertThat(output).contains("Search by words only, because the embedding service failed: status 500")
				.doesNotContain("bí mật");
	}

	@Test
	void doesNotWaitLongForTheService(CapturedOutput output) {
		long id = add("Vũ trụ", "Carl Sagan", science, 60_000, null);
		giveVectors();
		SERVICE.behavior = texts -> {
			sleep(3_000);
			return 200;
		};
		long start = System.nanoTime();
		assertWordsOnly(search.find("Vũ trụ", null), Reason.SERVICE, id);
		assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
		assertThat(output).contains("too slow");
	}

	@Test
	void goesOnWithWordsWhenTheVectorSearchFails() {
		long id = add("Vũ trụ", "Carl Sagan", science, 60_000, null);
		giveVectors();
		doThrow(new DataAccessResourceFailureException("x")).when(queries).booksByMeaning(any(), any(), any());
		assertWordsOnly(search.find("Vũ trụ", null), Reason.VECTOR_SEARCH, id);
	}

	/** Vectors of another model cannot be compared, so they count as missing. */
	@Test
	void goesOnWithWordsWithoutVectorsOfThisModel() {
		long id = add("Vũ trụ", "Carl Sagan", science, 60_000, null);
		assertWordsOnly(search.find("Vũ trụ", null), Reason.NO_VECTORS, id);
		giveVectors();
		jdbc.sql("UPDATE knowledge_document SET embedding_model = 'another'").update();
		assertWordsOnly(search.find("Vũ trụ", null), Reason.NO_VECTORS, id);
	}

	@Test
	void failsWhenTheDatabaseCannotSearchWords() {
		doThrow(new DataAccessResourceFailureException("x")).when(queries).booksByWords(any(), any());
		assertThatThrownBy(() -> search.find("Vũ trụ", null)).isInstanceOf(DataAccessResourceFailureException.class);
	}

	@Test
	void countsHowItSearched() {
		add("Vũ trụ", "Carl Sagan", science, 60_000, null);
		giveVectors();
		SimpleMeterRegistry measurements = new SimpleMeterRegistry();
		KnowledgeSearch measured = new KnowledgeSearch(queries, embeddings, limits, measurements);
		measured.find("Vũ trụ", null);
		SERVICE.behavior = texts -> 500;
		measured.find("Vũ trụ", null);
		assertThat(measurements.get("knowledge.search").tags("mode", "HYBRID", "reason", "NONE").counter().count()).isOne();
		assertThat(measurements.get("knowledge.search").tags("mode", "WORDS_ONLY", "reason", "SERVICE").counter().count())
				.isOne();
	}

	private static void assertWordsOnly(SearchResult result, Reason reason, long book) {
		assertThat(result.how()).isEqualTo(Mode.WORDS_ONLY);
		assertThat(result.reason()).isEqualTo(reason);
		assertThat(result.books()).containsExactly(book);
	}

	private List<Long> find(String question) {
		SearchResult result = search.find(question, null);
		assertThat(result.how()).isEqualTo(Mode.HYBRID);
		return result.books();
	}

	private long category(String name) {
		return jdbc.sql("INSERT INTO category (name) VALUES (:name) RETURNING id").param("name", name).query(Long.class)
				.single();
	}

	private long add(String title, String author, long category, int price, String description) {
		long id = jdbc.sql("""
				INSERT INTO book (title, author, category_id, condition, price, quantity, visible, description, search_text)
				VALUES (:title, :author, :category, 'GOOD', :price, 1, true, :description, '') RETURNING id
				""").param("title", title).param("author", author).param("category", category).param("price", price)
				.param("description", description).query(Long.class).single();
		documents.updateBooks(List.of(id));
		return id;
	}

	private void giveVectors() {
		new EmbeddingTask(queue, embeddings, new SimpleMeterRegistry()).work();
		SERVICE.requests.clear();
	}

	/** Much faster than one for each text. */
	private void giveOneVectorToAll() {
		jdbc.sql("""
				UPDATE knowledge_document SET status = 'READY', embedding = cast(:vector AS vector), embedding_model = :model
				""").param("vector", FakeEmbeddingService.vector("x")).param("model", embeddings.modelId()).update();
	}

	/** The book gets the vector of this text, so it is the nearest one. */
	private void sameVector(String text, long book) {
		giveVectors();
		jdbc.sql("UPDATE knowledge_document SET embedding = cast(:vector AS vector) WHERE book_id = :book")
				.param("vector", FakeEmbeddingService.vector(text)).param("book", book).update();
	}

	private static void sleep(long millis) {
		try {
			TimeUnit.MILLISECONDS.sleep(millis);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}
}
