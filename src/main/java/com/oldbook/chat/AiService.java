package com.oldbook.chat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.oldbook.store.ChatProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Asks the AI service of OpenAI. This is the only class that knows this service. The log says how it went, but never
 * contains a question, an answer or the key.
 */
@Component
class AiService {

	/** @param role "user" for the visitor, "assistant" for the AI */
	record Message(String role, String content) {
	}

	/** The form in which the AI must answer. */
	record Reply(String answer, List<Long> bookIds) {
	}

	/** There is no usable answer. The reason is only for the log. */
	static class UnavailableException extends Exception {

		private final boolean worthRetrying;

		UnavailableException(String reason, boolean worthRetrying) {
			super(reason);
			this.worthRetrying = worthRetrying;
		}
	}

	private static final Logger log = LoggerFactory.getLogger(AiService.class);

	/** Includes what the model thinks before it answers. */
	private static final int MAX_OUTPUT_TOKENS = 3000;
	private static final long PAUSE = TimeUnit.MILLISECONDS.toNanos(500);
	/** Other answers with status 429 are about money. Trying again would not help. */
	private static final Set<String> SHORT_LIMITS = Set.of("rate_limit_exceeded", "slow_down");

	private static final Map<String, Object> FORMAT = Map.of("type", "json_schema", "name", "reply", "strict", true,
			"schema", Map.of("type", "object",
					"properties", Map.of("answer", Map.of("type", "string"),
							"bookIds", Map.of("type", "array", "items", Map.of("type", "integer"))),
					"required", List.of("answer", "bookIds"),
					"additionalProperties", false));

	private final ChatProperties properties;
	private final JsonMapper json;
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	AiService(ChatProperties properties, JsonMapper json) {
		this.properties = properties;
		this.json = json;
	}

	/** Tries a second time after a short failure, if there is time left. */
	Reply ask(String instructions, List<Message> messages) throws UnavailableException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(properties.url()))
				.header("Authorization", "Bearer " + properties.key())
				.header("Content-Type", "application/json")
				.POST(BodyPublishers.ofString(json.writeValueAsString(Map.of(
						"model", properties.model(),
						"instructions", instructions,
						"input", messages,
						"text", Map.of("format", FORMAT),
						"reasoning", Map.of("effort", "low"),
						"max_output_tokens", MAX_OUTPUT_TOKENS,
						// The service must not keep the conversation for later requests.
						"store", false))))
				.build();
		long start = System.nanoTime();
		long end = start + properties.timeout().toNanos();
		try {
			try {
				return attempt(request, start, end);
			}
			catch (UnavailableException e) {
				if (!e.worthRetrying || end - System.nanoTime() <= PAUSE) {
					throw e;
				}
				log.info("Chat: {}, trying again", e.getMessage());
				TimeUnit.NANOSECONDS.sleep(PAUSE);
				return attempt(request, start, end);
			}
		}
		catch (UnavailableException e) {
			log.warn("Chat: no answer after {}ms: {}", milliseconds(start), e.getMessage());
			throw e;
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new UnavailableException("stopped", false);
		}
	}

	private Reply attempt(HttpRequest request, long start, long end) throws UnavailableException, InterruptedException {
		CompletableFuture<HttpResponse<String>> running = http.sendAsync(request, BodyHandlers.ofString());
		HttpResponse<String> response;
		try {
			// Includes reading the whole answer, which the timeout of HttpRequest does not.
			response = running.get(Math.max(0, end - System.nanoTime()), TimeUnit.NANOSECONDS);
		}
		catch (TimeoutException e) {
			throw new UnavailableException("too slow", false);
		}
		catch (ExecutionException e) {
			throw new UnavailableException(e.getCause().getClass().getSimpleName(), e.getCause() instanceof IOException);
		}
		finally {
			// Ends the request when nobody waits for it any more. Does nothing after an answer.
			running.cancel(true);
		}
		JsonNode body = read(response.body());
		if (response.statusCode() != 200) {
			String code = code(body.path("error").path("code"));
			boolean retry = response.statusCode() >= 500 || response.statusCode() == 429 && SHORT_LIMITS.contains(code);
			throw new UnavailableException("status " + response.statusCode() + " " + code, retry);
		}
		Reply reply = reply(body);
		JsonNode usage = body.path("usage");
		log.info("Chat: answered after {}ms, tokens in {} (cached {}), out {}", milliseconds(start),
				usage.path("input_tokens").asInt(0),
				usage.path("input_tokens_details").path("cached_tokens").asInt(0),
				usage.path("output_tokens").asInt(0));
		return reply;
	}

	private Reply reply(JsonNode body) throws UnavailableException {
		String status = code(body.path("status"));
		if (!status.equals("completed")) {
			throw new UnavailableException(status + " " + code(body.path("incomplete_details").path("reason")), false);
		}
		StringBuilder text = new StringBuilder();
		for (JsonNode item : body.path("output")) {
			for (JsonNode part : item.path("content")) {
				if (part.path("type").asString("").equals("refusal")) {
					throw new UnavailableException("refused", false);
				}
				if (part.path("type").asString("").equals("output_text")) {
					text.append(part.path("text").asString(""));
				}
			}
		}
		JsonNode reply = read(text.toString());
		String answer = reply.path("answer").asString("").strip();
		if (answer.isEmpty()) {
			throw new UnavailableException("unusable answer", false);
		}
		return new Reply(answer, reply.path("bookIds").valueStream().filter(JsonNode::canConvertToLong)
				.map(JsonNode::asLong).toList());
	}

	/** Gives an empty object when the text is not JSON, such as an error page of a server in between. */
	private JsonNode read(String text) {
		try {
			JsonNode node = json.readTree(text);
			return node == null ? json.createObjectNode() : node;
		}
		catch (JacksonException e) {
			return json.createObjectNode();
		}
	}

	/** Only short codes reach the log. Messages of the service can repeat a part of the key or the question. */
	private static String code(JsonNode node) {
		String code = node.asString("");
		return code.matches("[a-z_]{1,50}") ? code : "(no code)";
	}

	private static long milliseconds(long start) {
		return (System.nanoTime() - start) / 1_000_000;
	}
}
