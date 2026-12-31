package com.oldbook.chat;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import com.oldbook.IntegrationTest;
import com.oldbook.chat.FakeAi.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** OpenAI is asked first, and Anthropic when it fails. Both are servers on this computer. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ChatFallbackTest {

	private static final FakeAi OPENAI = new FakeAi();
	private static final FakeAi ANTHROPIC = new FakeAi();

	@DynamicPropertySource
	static void settings(DynamicPropertyRegistry registry) {
		// The first request of a program also loads the library, which can take 2 seconds on a busy computer.
		registry.add("chat.timeout", () -> "6s");
		registry.add("chat.openai.key", () -> "test-ai-key");
		registry.add("chat.openai.url", OPENAI::url);
		registry.add("chat.openai.timeout", () -> "5s");
		registry.add("chat.anthropic.key", () -> "test-anthropic-key");
		registry.add("chat.anthropic.url", ANTHROPIC::rootUrl);
		registry.add("chat.anthropic.timeout", () -> "5s");
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@BeforeEach
	void prepare() {
		OPENAI.reset();
		ANTHROPIC.reset();
		ANTHROPIC.does(() -> FakeAi.anthropic("end_turn", "{\"answer\":\"Từ Anthropic\",\"bookIds\":[]}"));
	}

	@AfterEach
	void clear() {
		jdbc.sql("DELETE FROM attempt").update();
	}

	@Test
	void asksOnlyTheFirstServiceWhileItAnswers() throws Exception {
		OPENAI.answers("Tiệm không có cuốn này.");
		ask().andExpect(status().isOk()).andExpect(jsonPath("$.answer").value("Tiệm không có cuốn này."));
		assertThat(OPENAI.requests).hasSize(1);
		assertThat(ANTHROPIC.requests).isEmpty();
	}

	static Stream<Response> failures() {
		return Stream.of(FakeAi.error(500, "server_error"), FakeAi.error(429, "credit_balance_exhausted"),
				FakeAi.error(401, "invalid_api_key"), FakeAi.cutOff(), FakeAi.text("Không phải JSON"),
				FakeAi.text("{\"answer\":\"\",\"bookIds\":[]}"), new Response(200, "<html>"));
	}

	@ParameterizedTest
	@MethodSource("failures")
	void asksTheNextServiceOnceWhenTheFirstOneFails(Response failure) throws Exception {
		OPENAI.does(() -> failure);
		ask().andExpect(status().isOk()).andExpect(jsonPath("$.answer").value("Từ Anthropic"));
		assertThat(OPENAI.requests).hasSize(1);
		assertThat(ANTHROPIC.requests).hasSize(1);
		assertThat(jdbc.sql("SELECT count(*) FROM attempt WHERE kind = 'CHAT_ALL'").query(Integer.class).single())
				.as("one question for the limits").isEqualTo(1);
	}

	@Test
	void givesAnthropicTheSameRulesConversationAndForm() throws Exception {
		OPENAI.does(() -> FakeAi.error(503, "server_is_overloaded"));
		send("""
				{"question":"Còn cuốn nào khác?","history":[
				{"question":"Có sách gì?","answer":"Có hai cuốn","bookIds":[7]}]}""").andExpect(status().isOk());

		assertThat(ANTHROPIC.keys).containsExactly("Bearer test-anthropic-key");
		JsonNode request = ANTHROPIC.requests.getFirst();
		assertThat(request.path("model").asString()).isEqualTo("claude-haiku-5-5");
		assertThat(request.path("system").asString()).isEqualTo(OPENAI.instructions());
		assertThat(request.path("messages").valueStream().map(message -> message.path("role").asString()))
				.containsExactly("user", "assistant", "user");
		assertThat(request.path("messages").get(2).path("content").asString()).isEqualTo("Còn cuốn nào khác?");
		assertThat(request.path("output_config").path("effort").asString()).isEqualTo("low");
		assertThat(request.path("output_config").path("format").path("schema").path("required").size()).isEqualTo(3);
	}

	static Stream<Response> refusals() {
		return Stream.of(FakeAi.refusal(), FakeAi.error(400, "invalid_prompt"));
	}

	@ParameterizedTest
	@MethodSource("refusals")
	void givesARefusedQuestionToNobodyElse(Response refusal) throws Exception {
		OPENAI.does(() -> refusal);
		unavailable(ask());
		assertThat(ANTHROPIC.requests).isEmpty();
	}

	static Stream<Response> anthropicFailures() {
		return Stream.of(FakeAi.anthropicError(529, "overloaded_error"), FakeAi.anthropicError(401, "authentication_error"),
				FakeAi.anthropicError(429, "rate_limit_error"), FakeAi.anthropicError(400, "invalid_request_error"),
				FakeAi.anthropic("refusal", ""), FakeAi.anthropic("max_tokens", "{\"answer\":\"a\",\"bookIds\":[]}"),
				FakeAi.anthropic("end_turn", "Không phải JSON"));
	}

	@ParameterizedTest
	@MethodSource("anthropicFailures")
	void saysThatTheChatIsUnavailableWhenBothFail(Response failure) throws Exception {
		OPENAI.does(() -> FakeAi.error(500, "server_error"));
		ANTHROPIC.does(() -> failure);
		unavailable(ask());
		assertThat(OPENAI.requests).hasSize(1);
		assertThat(ANTHROPIC.requests).hasSize(1);
	}

	/** OpenAI gets its 5 seconds, and Anthropic only the one that is left of 6. */
	@Test
	void neverTakesLongerThanTheTimeForAllServices(CapturedOutput output) throws Exception {
		CountDownLatch test = new CountDownLatch(1);
		OPENAI.does(() -> await(test));
		ANTHROPIC.does(() -> await(test));
		long start = System.nanoTime();
		unavailable(ask());
		assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isBetween(5900L, 7500L);
		test.countDown();
		assertThat(OPENAI.requests).hasSize(1);
		assertThat(ANTHROPIC.requests).hasSize(1);
		assertThat(output).contains("no answer from openai", "no answer from anthropic", "too slow");
	}

	@Test
	void logsTheServiceButNeitherKeysNorTexts(CapturedOutput output) throws Exception {
		OPENAI.does(() -> FakeAi.error(401, "invalid_api_key"));
		ask().andExpect(status().isOk());
		ANTHROPIC.does(() -> FakeAi.anthropicError(401, "authentication_error"));
		unavailable(ask());
		assertThat(output).contains("no answer from openai", "status 401 invalid_api_key", "anthropic answered after",
				"tokens in 900", "out 80", "no answer from anthropic", "status 401 authentication_error")
				.doesNotContain("Câu hỏi riêng", "Từ Anthropic", "test-ai-key", "test-anthropic-key");
	}

	private static Response await(CountDownLatch latch) {
		try {
			latch.await(10, TimeUnit.SECONDS);
			return new Response(200, "{}");
		}
		catch (InterruptedException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void unavailable(ResultActions result) throws Exception {
		result.andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("CHAT_UNAVAILABLE"));
	}

	private ResultActions ask() throws Exception {
		return send("{\"question\":\"Câu hỏi riêng\",\"history\":[]}");
	}

	private ResultActions send(String body) throws Exception {
		return mvc.perform(post("/api/chat").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
	}
}
