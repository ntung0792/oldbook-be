package com.oldbook.assistant;

import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.oldbook.assistant.AssistantUnavailable.Reason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The only place that calls OpenAI. Every call has a fixed most-it-can-cost that is taken from the
 * monthly budget first. Neither the key nor any message text is logged.
 */
@Component
class OpenAi {

	record Message(String role, String content) {
	}

	private static final Logger log = LoggerFactory.getLogger(OpenAi.class);
	private static final BigDecimal MILLION = new BigDecimal(1_000_000);

	private final AssistantProperties settings;
	private final AiBudget budget;
	private final JsonMapper json;
	private final RestClient http;

	OpenAi(AssistantProperties settings, AiBudget budget, JsonMapper json) {
		this.settings = settings;
		this.budget = budget;
		this.json = json;
		for (BigDecimal price : new BigDecimal[] {settings.chatInputPrice(), settings.chatOutputPrice(), settings.embeddingPrice()}) {
			if (price == null || price.signum() <= 0) {
				throw new IllegalStateException("Every assistant price must be set, or spending cannot be limited.");
			}
		}
		var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
		requests.setReadTimeout(settings.timeout());
		this.http = RestClient.builder().requestFactory(requests).baseUrl(settings.baseUrl())
				.defaultHeaders(headers -> {
					if (settings.ready()) {
						headers.setBearerAuth(settings.apiKey());
					}
				}).build();
	}

	List<float[]> embed(List<String> texts) {
		JsonNode response = call("/embeddings",
				Map.of("model", settings.embeddingModel(), "input", texts), settings.embeddingPrice(), 0,
				"prompt_tokens", null);
		List<float[]> vectors = new ArrayList<>();
		for (JsonNode item : response.path("data")) {
			float[] vector = new float[item.path("embedding").size()];
			for (int i = 0; i < vector.length; i++) {
				vector[i] = (float) item.path("embedding").get(i).asDouble();
			}
			if (item.path("index").asInt(-1) != vectors.size()) {
				throw new AssistantUnavailable(Reason.FAILED, "embeddings out of order");
			}
			vectors.add(vector);
		}
		if (vectors.size() != texts.size()) {
			throw new AssistantUnavailable(Reason.FAILED, "embedding count");
		}
		return vectors;
	}

	/** Asks the chat model for an answer in exactly the given JSON shape. */
	JsonNode ask(String name, Map<String, Object> schema, List<Message> input, int maxOutputTokens) {
		JsonNode response = call("/responses", Map.of(
				"model", settings.chatModel(),
				"input", input,
				"reasoning", Map.of("effort", settings.reasoningEffort()),
				"max_output_tokens", maxOutputTokens,
				"store", false,
				"text", Map.of("format", Map.of("type", "json_schema", "name", name, "strict", true, "schema", schema))),
				settings.chatInputPrice(), maxOutputTokens, "input_tokens", "output_tokens");
		if (!response.path("status").asString("").equals("completed")) {
			throw new AssistantUnavailable(Reason.FAILED, "answer not completed");
		}
		for (JsonNode item : response.path("output")) {
			for (JsonNode part : item.path("content")) {
				if (part.path("type").asString("").equals("output_text")) {
					try {
						return json.readTree(part.path("text").asString(""));
					}
					catch (JacksonException ex) {
						throw new AssistantUnavailable(Reason.FAILED, "answer is not JSON");
					}
				}
			}
		}
		throw new AssistantUnavailable(Reason.FAILED, "no answer text");
	}

	private JsonNode call(String path, Map<String, Object> body, BigDecimal inputPrice, int maxOutputTokens,
			String inputCount, String outputCount) {
		if (!settings.ready()) {
			throw new AssistantUnavailable(Reason.OFF, "switched off");
		}
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("OpenAI must not be called inside a database transaction.");
		}
		byte[] request = json.writeValueAsBytes(body);
		// A token is at least one byte, so the size of the request is a safe upper bound for its tokens.
		var hold = budget.hold(cost(request.length + 1000L, inputPrice).add(cost(maxOutputTokens, settings.chatOutputPrice())));
		if (hold == null) {
			throw new AssistantUnavailable(Reason.BUDGET_SPENT, "monthly limit reached");
		}
		JsonNode response;
		try {
			response = json.readTree(http.post().uri(path).contentType(MediaType.APPLICATION_JSON).body(request)
					.retrieve().body(byte[].class));
		}
		catch (RestClientResponseException ex) {
			// The error body can repeat part of the request or key, so only the status is logged.
			log.warn("OpenAI refused {} with status {}", path, ex.getStatusCode().value());
			throw new AssistantUnavailable(Reason.FAILED, "status " + ex.getStatusCode().value());
		}
		catch (ResourceAccessException ex) {
			log.warn("OpenAI could not be reached for {}: {}", path, ex.getMostSpecificCause().getClass().getSimpleName());
			if (ex.getCause() instanceof ConnectException) {
				budget.settle(hold, BigDecimal.ZERO); // nothing was sent
			}
			throw new AssistantUnavailable(Reason.FAILED, "not reached");
		}
		catch (RuntimeException ex) {
			log.warn("OpenAI gave an unreadable answer for {}: {}", path, ex.getClass().getSimpleName());
			throw new AssistantUnavailable(Reason.FAILED, "unreadable");
		}
		JsonNode usage = response.path("usage");
		if (usage.path(inputCount).isNumber()) {
			long input = usage.path(inputCount).asLong();
			long output = outputCount == null ? 0 : usage.path(outputCount).asLong(maxOutputTokens);
			BigDecimal real = cost(input, inputPrice).add(cost(output, settings.chatOutputPrice()));
			budget.settle(hold, real);
			budget.recordCall(input, output, real);
		}
		return response;
	}

	private static BigDecimal cost(long tokens, BigDecimal pricePerMillion) {
		return pricePerMillion.multiply(BigDecimal.valueOf(tokens)).divide(MILLION, 9, java.math.RoundingMode.UP);
	}
}
