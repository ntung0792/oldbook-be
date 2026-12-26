package com.oldbook;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.oldbook.common.VietnameseText;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A tiny local server that speaks OpenAI's two endpoints, for tests and local runs only. It compares
 * words, so it is far less clever than the real service, but it lets the whole flow run at no cost.
 */
public class OpenAiStandIn {

	public record Request(String path, String authorization, JsonNode body) {
	}

	private static final Map<String, String> SAME_MEANING = Map.of("trinh", "vuan", "tham", "vuan", "pha", "vuan", "an",
			"vuan", "be", "treem", "con", "treem", "nhi", "treem");
	private static final Set<String> COMMON = Set.of("sach", "tim", "cho", "minh", "cuon", "mot", "co", "nao", "khong",
			"va", "duoi", "tac", "gia", "the", "loai", "ngon", "ngu", "mo", "ta", "tieng", "viet", "nam", "k", "nha", "xuat", "ban");

	public final List<Request> requests = new CopyOnWriteArrayList<>();
	private final JsonMapper json = new JsonMapper();
	private final HttpServer server;

	public volatile int status = 200;
	public volatile long delayMillis;
	/** Replaces the built-in answers when set: (schema name, request body) to answer JSON text. */
	public volatile BiFunction<String, JsonNode, String> script;
	/** Requests containing these words get status 400. */
	public volatile String refuseTextWith;
	/** Runs while a request is being answered. */
	public volatile Runnable meanwhile;

	public OpenAiStandIn() {
		try {
			server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
		server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		server.createContext("/v1/embeddings", exchange -> handle(exchange, this::embeddings));
		server.createContext("/v1/responses", exchange -> handle(exchange, this::responses));
		server.start();
	}

	public String url() {
		return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
	}

	public void reset() {
		requests.clear();
		status = 200;
		delayMillis = 0;
		script = null;
		meanwhile = null;
		refuseTextWith = null;
	}

	private void handle(HttpExchange exchange, java.util.function.Function<JsonNode, Object> work) throws IOException {
		JsonNode body = json.readTree(exchange.getRequestBody().readAllBytes());
		requests.add(new Request(exchange.getRequestURI().getPath(), exchange.getRequestHeaders().getFirst("Authorization"), body));
		Runnable extra = meanwhile;
		if (extra != null) {
			extra.run();
		}
		try {
			Thread.sleep(delayMillis);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		String refused = refuseTextWith;
		int status = refused != null && body.toString().contains(refused) ? 400 : this.status;
		byte[] answer = json.writeValueAsBytes(status == 200 ? work.apply(body) : Map.of("error", Map.of("message", "echo " + body)));
		exchange.getResponseHeaders().add("Content-Type", "application/json");
		exchange.sendResponseHeaders(status, answer.length);
		exchange.getResponseBody().write(answer);
		exchange.close();
	}

	private Object embeddings(JsonNode body) {
		List<Object> data = new ArrayList<>();
		for (JsonNode text : body.get("input")) {
			data.add(Map.of("object", "embedding", "index", data.size(), "embedding", vector(text.asString())));
		}
		return Map.of("object", "list", "data", data, "usage", Map.of("prompt_tokens", 10 * data.size(), "total_tokens", 10));
	}

	private static float[] vector(String text) {
		float[] vector = new float[1536];
		vector[0] = 0.01f;
		for (String word : words(text)) {
			vector[1 + Math.floorMod(SAME_MEANING.getOrDefault(word, word).hashCode(), 1535)] += 1;
		}
		return vector;
	}

	private static List<String> words(String text) {
		return List.of(VietnameseText.plain(text).split(" ")).stream().filter(w -> !COMMON.contains(w)).distinct().toList();
	}

	private Object responses(JsonNode body) {
		String name = body.at("/text/format/name").asString();
		String answer = script != null ? script.apply(name, body) : name.equals("book_search") ? understand(body) : choose(body);
		return Map.of("status", "completed", "output",
				List.of(Map.of("type", "reasoning", "summary", List.of()),
						Map.of("type", "message", "role", "assistant", "content",
								List.of(Map.of("type", "output_text", "text", answer)))),
				"usage", Map.of("input_tokens", 1000, "output_tokens", 200, "total_tokens", 1200));
	}

	private String understand(JsonNode body) {
		List<JsonNode> messages = body.get("input").valueStream().skip(1).toList();
		String question = messages.getLast().get("content").asString();
		String plain = VietnameseText.plain(question);
		boolean offTopic = plain.contains("thoi tiet") || plain.contains("giao hang") || plain.contains("bo qua");
		Long most = null;
		String phrase = question;
		Matcher limit = Pattern.compile("duoi (\\d+)").matcher(plain);
		if (limit.find()) {
			most = Long.parseLong(limit.group(1)) * 1000;
		}
		if (plain.contains("re hon") && messages.size() > 1) {
			phrase = messages.getFirst().get("content").asString();
			Matcher price = Pattern.compile("(\\d{1,3}(?:\\.\\d{3})+)").matcher(messages.get(messages.size() - 2).get("content").asString());
			while (price.find()) {
				long value = Long.parseLong(price.group(1).replace(".", ""));
				most = most == null ? value - 1 : Math.min(most, value - 1);
			}
		}
		Matcher quoted = Pattern.compile("\"([^\"]+)\"").matcher(question);
		var answer = new java.util.HashMap<String, Object>(Map.of("on_topic", !offTopic, "search_text", phrase));
		answer.put("title_or_author", quoted.find() ? quoted.group(1) : null);
		answer.put("min_price_vnd", null);
		answer.put("max_price_vnd", most);
		answer.put("category", null);
		return json.writeValueAsString(answer);
	}

	private String choose(JsonNode body) {
		String content = body.get("input").valueStream().toList().getLast().get("content").asString();
		String[] parts = content.split("\nREADER'S WISH: ");
		JsonNode books = json.readTree(parts[0].substring(parts[0].indexOf('\n') + 1));
		List<Object> suggestions = new ArrayList<>();
		for (JsonNode book : books) {
			suggestions.add(Map.of("book_number", book.get("book_number").asLong(), "reason",
					"Phần giới thiệu của cuốn này gần với điều bạn tìm."));
			if (suggestions.size() == 3) {
				break;
			}
		}
		return json.writeValueAsString(Map.of("introduction", "Mình tìm được vài cuốn cho bạn.", "suggestions", suggestions));
	}

}
