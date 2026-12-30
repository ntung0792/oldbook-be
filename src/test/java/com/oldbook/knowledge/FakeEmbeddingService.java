package com.oldbook.knowledge;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.IntStream;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Makes vectors on this computer in the form of OpenAI or Ollama. The same text always gets the same vector. */
final class FakeEmbeddingService {

	private static final JsonMapper JSON = new JsonMapper();

	/** The texts of each request. */
	final List<List<String>> requests = new CopyOnWriteArrayList<>();
	final List<JsonNode> bodies = new CopyOnWriteArrayList<>();
	private final HttpServer server;
	/** Returns the status of the answer. It can also wait, or change something in the meantime. */
	volatile Function<List<String>, Integer> behavior = texts -> 200;
	volatile int length = 1_024;

	FakeEmbeddingService() {
		try {
			server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
		server.setExecutor(Executors.newCachedThreadPool(Thread.ofPlatform().daemon().factory()));
		server.createContext("/v1/embeddings", exchange -> answer(exchange, true));
		server.createContext("/api/embed", exchange -> answer(exchange, false));
		server.start();
	}

	void reset() {
		requests.clear();
		bodies.clear();
		behavior = texts -> 200;
		length = 1_024;
	}

	String url() {
		return "http://localhost:" + server.getAddress().getPort();
	}

	private void answer(HttpExchange exchange, boolean openAi) throws IOException {
		JsonNode body = JSON.readTree(exchange.getRequestBody().readAllBytes());
		List<String> texts = body.path("input").isArray()
				? body.path("input").valueStream().map(JsonNode::asString).toList()
				: List.of(body.path("input").asString());
		bodies.add(body);
		requests.add(texts);
		int status = behavior.apply(texts);
		// The errors repeat the text, like some real services.
		String answer = status != 200 ? "{\"error\":{\"message\":%s,\"code\":\"some_code\"}}"
				.formatted(JSON.writeValueAsString("bad: " + texts.getFirst())) : openAi ? openAi(texts) : ollama(texts);
		byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().add("Content-Type", "application/json");
		exchange.sendResponseHeaders(status, bytes.length);
		exchange.getResponseBody().write(bytes);
		exchange.close();
	}

	/** In the wrong order on purpose. Only the index says which text it is. */
	private String openAi(List<String> texts) {
		return "{\"object\":\"list\",\"model\":\"m\",\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1},\"data\":["
				+ String.join(",", IntStream.range(0, texts.size()).map(i -> texts.size() - 1 - i)
						.mapToObj(i -> "{\"object\":\"embedding\",\"index\":%d,\"embedding\":%s}"
								.formatted(i, vector(texts.get(i), length))).toList()) + "]}";
	}

	private String ollama(List<String> texts) {
		return "{\"model\":\"m\",\"embeddings\":[" + String.join(",",
				texts.stream().map(text -> vector(text, length)).toList()) + "]}";
	}

	static String vector(String text) {
		return vector(text, 1_024);
	}

	/** Short numbers, so nothing is rounded on the way to the database. */
	private static String vector(String text, int length) {
		Random random = new Random(text.hashCode());
		return "[" + String.join(",", IntStream.range(0, length)
				.mapToObj(i -> String.valueOf((random.nextInt(2_001) - 1_000) / 1_000f)).toList()) + "]";
	}
}
