package com.oldbook.chat;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

/** Ollama is asked after OpenAI. There is no key for Anthropic, so it is skipped. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ChatOllamaTest {

	private static final FakeAi OPENAI = new FakeAi();
	private static final FakeAi OLLAMA = new FakeAi();

	@DynamicPropertySource
	static void settings(DynamicPropertyRegistry registry) {
		registry.add("chat.openai.key", () -> "test-ai-key");
		registry.add("chat.openai.url", OPENAI::url);
		registry.add("chat.ollama.url", OLLAMA::rootUrl);
		registry.add("chat.ollama.model", () -> "another-model:1b");
		// Leaves room for 6,600 characters of text.
		registry.add("chat.ollama.context", () -> "4000");
		registry.add("chat.ollama.timeout", () -> "4s");
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@BeforeEach
	void prepare() {
		OPENAI.reset();
		OPENAI.does(() -> FakeAi.error(429, "credit_balance_exhausted"));
		OLLAMA.reset();
		OLLAMA.does(() -> FakeAi.ollama("stop", "{\"answer\":\"Từ Ollama\",\"bookIds\":[]}"));
	}

	@AfterEach
	void clear() {
		jdbc.sql("DELETE FROM attempt").update();
	}

	@Test
	void answersWhenOpenAiFails(CapturedOutput output) throws Exception {
		ask("Câu hỏi riêng").andExpect(status().isOk()).andExpect(jsonPath("$.answer").value("Từ Ollama"));

		assertThat(OLLAMA.requests).hasSize(1);
		JsonNode request = OLLAMA.requests.getFirst();
		assertThat(request.path("model").asString()).isEqualTo("another-model:1b");
		assertThat(request.path("think").asBoolean(true)).isFalse();
		assertThat(request.path("options").path("num_ctx").asInt()).isEqualTo(4000);
		assertThat(request.path("options").path("num_predict").asInt()).isEqualTo(1000);
		assertThat(request.path("format").path("required").size()).isEqualTo(3);
		assertThat(request.path("messages").get(0).path("role").asString()).isEqualTo("system");
		assertThat(request.path("messages").get(0).path("content").asString()).isEqualTo(OPENAI.instructions());
		assertThat(request.path("messages").get(1).path("content").asString()).isEqualTo("Câu hỏi riêng");
		// How long the model stays loaded is a setting of Ollama itself.
		assertThat(request.path("keep_alive").isMissingNode()).isTrue();
		assertThat(output).contains("ollama answered after", "tokens in 4300", "out 60");
	}

	/** An amount that the AI was not told is probably invented. */
	@Test
	void answersWhenOpenAiInventsAnAmount(CapturedOutput output) throws Exception {
		OPENAI.answers("Giá 45.000 ₫ nhé");
		ask("Câu hỏi riêng").andExpect(status().isOk()).andExpect(jsonPath("$.answer").value("Từ Ollama"));
		assertThat(output).contains("no answer from openai", "1 amounts that the AI was not told").doesNotContain("45.000");
	}

	static Stream<Response> failures() {
		return Stream.of(FakeAi.ollamaError(503), FakeAi.ollamaError(404), FakeAi.ollamaError(500),
				FakeAi.ollama("length", "{\"answer\":\"a\",\"bookIds\":[]}"), FakeAi.ollama("stop", "Không phải JSON"));
	}

	/** Busy, without the model, broken, cut off and unusable. */
	@ParameterizedTest
	@MethodSource("failures")
	void isAskedOnlyOnceWhenItFails(Response failure, CapturedOutput output) throws Exception {
		OLLAMA.does(() -> failure);
		unavailable(ask("Câu hỏi riêng"));
		assertThat(OLLAMA.requests).hasSize(1);
		assertThat(output).contains("no answer from ollama")
				.contains(failure.status() == 200 ? "answer" : "status " + failure.status())
				.doesNotContain("Câu hỏi riêng");
	}

	@Test
	void isAskedOnlyOnceWhenItIsTooSlow(CapturedOutput output) throws Exception {
		OLLAMA.pause = 1000;
		unavailable(ask("Câu hỏi riêng"));
		assertThat(OLLAMA.requests).hasSize(1);
		assertThat(output).contains("no answer from ollama", "too slow");
	}

	/** Ollama would drop a part of the text without an error. */
	@Test
	void isNotAskedWhenTheTextIsTooLongForIt(CapturedOutput output) throws Exception {
		String turn = "{\"question\":\"a\",\"answer\":\"%s\",\"bookIds\":[]}".formatted("a".repeat(2000));
		unavailable(send("{\"question\":\"b\",\"history\":[%s,%s,%s]}".formatted(turn, turn, turn)));
		assertThat(OPENAI.requests).hasSize(1);
		assertThat(OLLAMA.requests).isEmpty();
		assertThat(output).contains("ollama not asked");
	}

	private static void unavailable(ResultActions result) throws Exception {
		result.andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("CHAT_UNAVAILABLE"));
	}

	private ResultActions ask(String question) throws Exception {
		return send("{\"question\":\"%s\",\"history\":[]}".formatted(question));
	}

	private ResultActions send(String body) throws Exception {
		return mvc.perform(post("/api/chat").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
	}
}
