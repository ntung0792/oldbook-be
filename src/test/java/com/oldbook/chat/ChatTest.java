package com.oldbook.chat;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasLength;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import com.oldbook.IntegrationTest;
import com.oldbook.catalog.BookSaved;
import com.oldbook.chat.FakeAi.Response;
import com.oldbook.store.SettingsSaved;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** Questions to the AI assistant, answered by a server on this computer instead of the real AI. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ChatTest {

	private static final FakeAi AI = new FakeAi();

	@DynamicPropertySource
	static void settings(DynamicPropertyRegistry registry) {
		registry.add("chat.openai.key", () -> "test-ai-key");
		registry.add("chat.openai.url", AI::url);
		registry.add("chat.openai.timeout", () -> "3s");
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	HikariDataSource connections;

	@Autowired
	ApplicationEventPublisher events;

	@BeforeEach
	void prepare() {
		clear();
		AI.reset();
		jdbc.sql("INSERT INTO category (name) VALUES ('Văn học')").update();
	}

	@AfterEach
	void clear() {
		jdbc.sql("DELETE FROM attempt").update();
		jdbc.sql("DELETE FROM book_photo").update();
		jdbc.sql("DELETE FROM book").update();
		jdbc.sql("DELETE FROM category").update();
		jdbc.sql("""
				UPDATE store_setting SET name = DEFAULT, address = NULL, phone = NULL, email = NULL, delivery_fee = NULL,
				    bank_name = NULL, bank_account_number = NULL, bank_account_holder = NULL, bank_qr_code = NULL,
				    policies = NULL
				""").update();
		events.publishEvent(new SettingsSaved());
	}

	@Test
	void answersWithCardsFromTheDatabase() throws Exception {
		long first = book("Mắt biếc", 50000, 1, true);
		long second = book("Số đỏ", 30000, 2, true);
		AI.answers(" Tiệm có hai cuốn này. ", second, first);
		ask("Có sách của Tác giả không?").andExpect(status().isOk())
				.andExpect(jsonPath("$.answer").value("Tiệm có hai cuốn này."))
				.andExpect(jsonPath("$.books[*].title").value(contains("Số đỏ", "Mắt biếc")))
				.andExpect(jsonPath("$.books[0].price").value(30000))
				.andExpect(jsonPath("$.books[0].condition").value("GOOD"))
				.andExpect(jsonPath("$.books[0].coverUrl").isNotEmpty());

		assertThat(AI.keys).containsExactly("Bearer test-ai-key");
		JsonNode request = AI.requests.getFirst();
		assertThat(request.path("model").asString()).isEqualTo("gpt-6-luna");
		assertThat(request.path("reasoning").path("effort").asString()).isEqualTo("low");
		assertThat(request.path("store").asBoolean(true)).isFalse();
		assertThat(request.path("text").path("format").path("strict").asBoolean()).isTrue();
		assertThat(AI.instructions()).contains("id " + first + " | Mắt biếc | tác giả: Tác giả | danh mục: Văn học | giá: 50.000 ₫"
				+ " | còn 1 cuốn | tình trạng: Tốt", "Tiệm đang bán 2 cuốn khác nhau", "không phải tất cả");
	}

	@Test
	void showsNoBookThatTheAiInventedOrRepeated() throws Exception {
		long real = book("Có thật", 50000, 1, true);
		long hidden = book("Đang ẩn", 50000, 1, false);
		AI.answers("Đây nhé", 999_999L, hidden, real, real, -1L);
		ask("Có sách của Tác giả không?").andExpect(jsonPath("$.books[*].id").value(contains((int) real)));
	}

	@Test
	void showsNoCardForABookSoldWhileTheAiWasThinking() throws Exception {
		long id = book("Bán mất rồi", 50000, 1, true);
		AI.does(() -> {
			jdbc.sql("UPDATE book SET quantity = 0").update();
			return FakeAi.reply("Còn một cuốn", id);
		});
		ask("Bán mất rồi còn không?").andExpect(status().isOk()).andExpect(jsonPath("$.books").isEmpty());
	}

	@Test
	void neverTellsTheAiAboutHiddenAndSoldBooksOrBankDetails() throws Exception {
		book("Đang bán", 50000, 1, true);
		book("Đang ẩn", 50000, 1, false);
		book("Đã bán hết", 50000, 0, true);
		jdbc.sql("""
				UPDATE store_setting SET name = 'Tiệm A', address = '12 Đường Mẫu', phone = '0900000000',
				    delivery_fee = 30000, free_delivery_from = 500000,
				    bank_name = 'Ngân hàng Bí Mật', bank_account_number = '777888999', bank_account_holder = 'CHU TIEM MAU'
				""").update();
		ask("Mua sách của Tác giả thì trả tiền thế nào?").andExpect(status().isOk());
		assertThat(AI.instructions()).contains("Đang bán", "Tiệm A", "12 Đường Mẫu", "0900000000",
				"30.000 ₫, miễn phí cho đơn có tiền sách từ 500.000 ₫",
				"hoặc chuyển khoản", "48 giờ");
		assertThat(AI.requests.getFirst().toString()).doesNotContain("Đang ẩn", "Đã bán hết", "Bí Mật", "777888999",
				"CHU TIEM MAU");
	}

	@Test
	void saysWhichPoliciesAreMissing() throws Exception {
		ask("Có được đổi trả không?");
		assertThat(AI.instructions()).contains("- Đổi trả: chưa công bố",
				"- Thời gian và khu vực giao hàng: chưa công bố", "- Sách giao sai hoặc bị hỏng: chưa công bố");

		jdbc.sql("UPDATE store_setting SET policies = E'ĐỔI TRẢ:\\ntrong 3 ngày.'").update();
		events.publishEvent(new SettingsSaved());
		ask("Có được đổi trả không?");
		assertThat(AI.instructions()).contains("[C1] ĐỔI TRẢ:\ntrong 3 ngày.",
				"- Thời gian và khu vực giao hàng: chưa công bố").doesNotContain("- Đổi trả: chưa công bố");
	}

	@Test
	void saysThatOrdersAreNotAcceptedYet() throws Exception {
		ask("Đặt hàng thế nào?");
		assertThat(AI.instructions()).contains("chưa nhận đơn trên trang web", "không có cuốn nào đang bán")
				.doesNotContain("null");
	}

	@Test
	void givesTheAiTheEarlierQuestionsWithoutPhoneNumbersAndEmails() throws Exception {
		send("""
				{"question":"Gọi mình số +84 912 345 678 nhé, cuốn 100.000 đó","history":[
				{"question":"Mình là a.b@example.com, 0912.345.678","answer":"Chào 0912345678","bookIds":[7]}]}""")
				.andExpect(status().isOk());
		JsonNode input = AI.requests.getFirst().path("input");
		assertThat(input.valueStream().map(message -> message.path("role").asString()))
				.containsExactly("user", "assistant", "user");
		assertThat(input.get(0).path("content").asString()).isEqualTo("Mình là [đã ẩn], [đã ẩn]");
		assertThat(input.get(1).path("content").asString()).contains("Chào [đã ẩn]", "\"bookIds\":[7]");
		assertThat(input.get(2).path("content").asString()).isEqualTo("Gọi mình số [đã ẩn] nhé, cuốn 100.000 đó");
	}

	@Test
	void sortsTheBooksByPriceAndComparesTheOnesFromTheConversation() throws Exception {
		long expensive = book("Cuốn đắt", 90000, 1, true);
		book("Cuốn vừa", 50000, 1, true);
		long cheap = book("Cuốn rẻ", 30000, 1, true);
		long sold = book("Đã bán hết", 10000, 0, true);
		send("""
				{"question":"Cuốn nào rẻ nhất?","history":[
				{"question":"Gợi ý sách","answer":"Ba cuốn này","bookIds":[%d,%d,%d]}]}""".formatted(expensive, sold, cheap))
				.andExpect(status().isOk());
		assertThat(AI.instructions()).containsSubsequence("| Cuốn rẻ |", "| Cuốn vừa |", "| Cuốn đắt |")
				.endsWith("""
						# Những cuốn đã nhắc trong cuộc trò chuyện
						- Rẻ nhất trong những cuốn đã nhắc: Cuốn rẻ, 30.000 ₫
						- Đắt nhất trong những cuốn đã nhắc: Cuốn đắt, 90.000 ₫""")
				.doesNotContain("Đã bán hết").containsOnlyOnce("id " + cheap + " |")
				.containsPattern("\\| Cuốn rẻ \\|.*\\| đã nhắc").containsPattern("\\| Cuốn đắt \\|.*\\| đã nhắc")
				.doesNotContainPattern("\\| Cuốn vừa \\|.*\\| đã nhắc");
	}

	@Test
	void logsWhatWasFoundAndWhichOfItTheAiUsed(CapturedOutput output) throws Exception {
		long id = book("Mắt biếc", 50000, 1, true);
		jdbc.sql("UPDATE store_setting SET policies = E'ĐỔI TRẢ:\\ntrong 3 ngày.'").update();
		events.publishEvent(new SettingsSaved());
		AI.does(() -> FakeAi.text("{\"answer\":\"Còn nhé\",\"bookIds\":[],\"evidence\":[\"S1\",\"C1\",\"S9\",\"x\",\"S1\"]}"));
		ask("Mắt biếc còn không?").andExpect(status().isOk());
		assertThat(output).contains("search=words reason=OFF, books [" + id + "], policy parts 1, left out 0, used=S1,C1");
		AI.answers("Chào bạn");
		ask("Mắt biếc còn không?").andExpect(status().isOk());
		assertThat(output).contains("used=0");
		AI.does(() -> FakeAi.error(500, "server_error"));
		unavailable(ask("Mắt biếc còn không?"));
		assertThat(output).contains("used=no answer").doesNotContain("còn không");
	}

	@Test
	void saysThatTheSearchWasLimitedWhenWordsAloneFoundNothing() throws Exception {
		book("Mắt biếc", 50000, 1, true);
		ask("Tiểu thuyết trinh thám").andExpect(status().isOk());
		assertThat(AI.instructions()).contains("Đừng kết luận là không có cuốn phù hợp", "Tiệm đang bán 1 cuốn")
				.doesNotContain("| Mắt biếc |");
	}

	@ParameterizedTest
	@ValueSource(strings = { "Giao trong 3 ngày. C1", "Giao trong 3 ngày [C1].", "Giao trong 3 ngày [S1, C12].",
			"Giao trong 3 ngày. S1, C1." })
	void removesTheNumbersOfEvidenceFromTheAnswer(String answer) throws Exception {
		AI.answers(answer);
		ask("Bao lâu thì nhận được sách?").andExpect(jsonPath("$.answer").value("Giao trong 3 ngày."));
		AI.answers("Có sách luyện thi C1");
		ask("Có sách tiếng Anh không?").andExpect(jsonPath("$.answer").value("Có sách luyện thi C1"));
	}

	@Test
	void countsAmountsThatTheAiInvented(CapturedOutput output) throws Exception {
		book("Mắt biếc", 50000, 1, true);
		AI.answers("Giá 50.000 ₫ nhé");
		ask("Mắt biếc giá bao nhiêu?");
		assertThat(output).doesNotContain("was not told");
		AI.answers("Giá 45.000 ₫ nhé");
		ask("Mắt biếc giá bao nhiêu?").andExpect(status().isOk());
		assertThat(output).contains("1 amounts that the AI was not told").doesNotContain("45.000");
	}

	/** The rest of the website may still work, for example while the table of the search is locked. */
	@Test
	void isUnavailableWhenTheSearchFails() throws Exception {
		jdbc.sql("ALTER TABLE knowledge_document RENAME TO knowledge_document_away").update();
		try {
			unavailable(ask("Mắt biếc"));
		}
		finally {
			jdbc.sql("ALTER TABLE knowledge_document_away RENAME TO knowledge_document").update();
		}
		assertThat(AI.requests).isEmpty();
	}

	@Test
	void shortensAnAnswerThatTheNextQuestionCouldNotRepeat() throws Exception {
		AI.answers("a".repeat(3000));
		ask("Kể dài nhé").andExpect(jsonPath("$.answer").value(hasLength(2000)));
	}

	@ParameterizedTest
	@ValueSource(strings = { "{}", "{\"question\":\" \",\"history\":[]}", "{\"question\":\"a\"}",
			"{\"question\":\"a\",\"history\":[null]}",
			"{\"question\":\"a\",\"history\":[{\"question\":\"a\",\"answer\":\"b\"}]}" })
	void refusesAnIncompleteQuestion(String body) throws Exception {
		send(body).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
		assertThat(AI.requests).isEmpty();
	}

	@Test
	void refusesTextsThatAreTooLong() throws Exception {
		String turn = "{\"question\":\"a\",\"answer\":\"b\",\"bookIds\":[]}";
		String history = "{\"question\":\"a\",\"history\":[%s]}";
		ask("a".repeat(500)).andExpect(status().isOk());
		ask("a".repeat(501)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("question"))
				.andExpect(jsonPath("$.fields[0].code").value("LENGTH"));
		send(history.formatted(String.join(",", List.of(turn, turn, turn, turn)))).andExpect(status().isOk());
		send(history.formatted(String.join(",", List.of(turn, turn, turn, turn, turn)))).andExpect(status().isBadRequest());
		send(history.formatted(turn.replace("\"b\"", "\"" + "b".repeat(2001) + "\""))).andExpect(status().isBadRequest());
		send(history.formatted(turn.replace("[]", "[1,2,3,4,5,6]"))).andExpect(status().isBadRequest());
	}

	@Test
	void needsTheTokenAgainstOtherSites() throws Exception {
		mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON)
				.content("{\"question\":\"a\",\"history\":[]}")).andExpect(status().isForbidden());
		assertThat(AI.requests).isEmpty();
	}

	@Test
	void limitsTheQuestionsOfOneVisitorAndOfAllVisitors() throws Exception {
		for (int i = 0; i < 20; i++) {
			ask("Câu hỏi").andExpect(status().isOk());
		}
		ask("Câu hỏi").andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("TOO_MANY_ATTEMPTS"));

		jdbc.sql("DELETE FROM attempt WHERE kind = 'CHAT'").update();
		jdbc.sql("INSERT INTO attempt (kind, visitor_id, created_at) SELECT 'CHAT_ALL', 'all', now() - interval '23 hours'"
				+ " FROM generate_series(1, 179)").update();
		ask("Câu hỏi").andExpect(status().isOk());
		unavailable(ask("Câu hỏi"));
		assertThat(AI.requests).hasSize(21);
	}

	@Test
	void answersFourQuestionsAtTheSameMomentWithoutHoldingTheDatabase() throws Exception {
		CountDownLatch thinking = new CountDownLatch(4);
		CountDownLatch enough = new CountDownLatch(1);
		AI.does(() -> {
			thinking.countDown();
			await(enough);
			return FakeAi.reply("Xong");
		});
		try (var visitors = Executors.newFixedThreadPool(4)) {
			List<Future<ResultActions>> answers = new ArrayList<>();
			for (int i = 0; i < 4; i++) {
				answers.add(visitors.submit(() -> ask("Câu hỏi")));
			}
			await(thinking);
			assertThat(connections.getHikariPoolMXBean().getActiveConnections()).isZero();
			unavailable(ask("Câu thứ năm"));
			mvc.perform(get("/api/books")).andExpect(status().isOk());
			enough.countDown();
			for (Future<ResultActions> answer : answers) {
				answer.get().andExpect(status().isOk());
			}
		}
		ask("Lại có chỗ").andExpect(status().isOk());
	}

	static Stream<Response> failures() {
		return Stream.of(FakeAi.error(503, "server_is_overloaded"), FakeAi.error(500, "server_error"),
				FakeAi.error(429, "rate_limit_exceeded"), FakeAi.error(401, "invalid_api_key"), FakeAi.error(429, "credit_balance_exhausted"),
				FakeAi.error(429, "project_spend_limit_exceeded"), FakeAi.error(400, "model_not_found"),
				new Response(200, "<html>"), new Response(200, "{}"), FakeAi.text("Không phải JSON"),
				FakeAi.text("{\"answer\":\" \",\"bookIds\":[]}"),
				FakeAi.refusal(), FakeAi.cutOff());
	}

	@ParameterizedTest
	@MethodSource("failures")
	void asksOnlyOnceWhateverHappens(Response failure) throws Exception {
		AI.does(() -> failure);
		unavailable(ask("Câu hỏi"));
		assertThat(AI.requests).hasSize(1);
	}

	@Test
	void stopsWaitingForASlowAi() throws Exception {
		CountDownLatch test = new CountDownLatch(1);
		AI.does(() -> {
			await(test);
			return FakeAi.reply("Quá muộn");
		});
		long start = System.nanoTime();
		unavailable(ask("Câu hỏi"));
		assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isBetween(2900L, 8000L);
		test.countDown();
		assertThat(AI.requests).hasSize(1);
	}

	@Test
	void stopsWaitingForAnAnswerThatComesInSmallParts() throws Exception {
		AI.pause = 500;
		long start = System.nanoTime();
		unavailable(ask("Câu hỏi"));
		assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isBetween(2900L, 4500L);
	}

	@Test
	void logsNeitherQuestionsNorAnswersNorTheKey(CapturedOutput output) throws Exception {
		AI.answers("Câu trả lời riêng");
		ask("Câu hỏi riêng").andExpect(status().isOk());
		AI.does(() -> FakeAi.error(401, "invalid_api_key"));
		ask("Câu hỏi riêng");
		assertThat(output).contains("tokens in 7000 (cached 6000), out 150", "status 401 invalid_api_key")
				.doesNotContain("riêng", "test-ai-key");
	}

	@Test
	void tellsTheWebsiteThatTheAssistantIsOn() throws Exception {
		mvc.perform(get("/api/store")).andExpect(jsonPath("$.chatOn").value(true));
	}

	private static void await(CountDownLatch latch) {
		try {
			assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
		}
		catch (InterruptedException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void unavailable(ResultActions result) throws Exception {
		result.andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("CHAT_UNAVAILABLE"));
	}

	private ResultActions ask(String question) throws Exception {
		return send("{\"question\":\"" + question + "\",\"history\":[]}");
	}

	private ResultActions send(String body) throws Exception {
		return mvc.perform(post("/api/chat").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private long book(String title, int price, int quantity, boolean visible) {
		long id = jdbc.sql("""
				INSERT INTO book (title, author, category_id, condition, price, quantity, visible, search_text)
				SELECT :title, 'Tác giả', id, 'GOOD', :price, :quantity, :visible, '' FROM category RETURNING id
				""").param("title", title).param("price", price).param("quantity", quantity).param("visible", visible)
				.query(Long.class).single();
		events.publishEvent(new BookSaved(id));
		jdbc.sql("INSERT INTO book_photo (id, book_id, position) VALUES (:photo, :book, 0)")
				.param("photo", UUID.randomUUID()).param("book", id).update();
		return id;
	}
}
