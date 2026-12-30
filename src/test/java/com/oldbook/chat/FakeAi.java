package com.oldbook.chat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Answers on this computer in the form of OpenAI, Anthropic or Ollama, and remembers what it was asked. */
final class FakeAi {

	record Response(int status, String body) {
	}

	private static final JsonMapper JSON = new JsonMapper();

	final List<JsonNode> requests = new CopyOnWriteArrayList<>();
	final List<String> keys = new CopyOnWriteArrayList<>();
	/** The pause after each 20 bytes of the answer, which has more than 500. Zero sends it at once. */
	volatile long pause;
	private final HttpServer server;
	/** Runs for every request, so a test can wait or count in it. */
	private volatile Supplier<Response> next;

	FakeAi() {
		try {
			server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
		server.setExecutor(Executors.newCachedThreadPool(Thread.ofPlatform().daemon().factory()));
		server.createContext("/v1/responses", this::answer);
		server.createContext("/v1/messages", this::answer);
		server.createContext("/api/chat", this::answer);
		server.start();
	}

	private void answer(HttpExchange exchange) throws IOException {
		keys.add(exchange.getRequestHeaders().getFirst("Authorization"));
		requests.add(JSON.readTree(exchange.getRequestBody().readAllBytes()));
		Response response = next.get();
		byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().add("Content-Type", "application/json");
		exchange.sendResponseHeaders(response.status(), body.length);
		int part = pause == 0 ? body.length : 20;
		for (int start = 0; start < body.length; start += part) {
			exchange.getResponseBody().write(body, start, Math.min(part, body.length - start));
			exchange.getResponseBody().flush();
			sleep(pause);
		}
		exchange.close();
	}

	/** The address as in the settings for OpenAI. */
	String url() {
		return rootUrl() + "/v1";
	}

	/** The address as in the settings for Anthropic and Ollama. */
	String rootUrl() {
		return "http://localhost:" + server.getAddress().getPort();
	}

	void reset() {
		requests.clear();
		keys.clear();
		pause = 0;
		answers("Chào bạn!");
	}

	void does(Supplier<Response> action) {
		next = action;
	}

	void answers(String answer, Long... bookIds) {
		does(() -> reply(answer, bookIds));
	}

	static Response reply(String answer, Long... bookIds) {
		return text(JSON.writeValueAsString(new AiService.Reply(answer, List.of(bookIds), List.of())));
	}

	/** A complete answer with this text, which can be wrong. */
	static Response text(String text) {
		return response("\"status\":\"completed\"",
				"{\"type\":\"output_text\",\"text\":%s,\"annotations\":[]}".formatted(JSON.writeValueAsString(text)));
	}

	static Response refusal() {
		return response("\"status\":\"completed\"", "{\"type\":\"refusal\",\"refusal\":\"No\"}");
	}

	/** An answer that would be fine, but the AI says that it had to stop early. */
	static Response cutOff() {
		return response("\"status\":\"incomplete\",\"incomplete_details\":{\"reason\":\"max_output_tokens\"}",
				"{\"type\":\"output_text\",\"text\":\"{\\\"answer\\\":\\\"a\\\",\\\"bookIds\\\":[]}\",\"annotations\":[]}");
	}

	private static Response response(String status, String content) {
		return new Response(200, """
				{"id":"r","object":"response","created_at":1,"model":"gpt-6-luna","parallel_tool_calls":true,"tools":[],
				"tool_choice":"auto",%s,"output":[{"type":"reasoning","id":"t","summary":[]},
				{"type":"message","id":"m","role":"assistant","status":"completed","content":[%s]}],
				"usage":{"input_tokens":7000,"input_tokens_details":{"cached_tokens":6000},"output_tokens":150,
				"output_tokens_details":{"reasoning_tokens":10},"total_tokens":7150}}""".formatted(status, content));
	}

	/** An answer of Anthropic. It has no content when "stop" is "refusal". */
	static Response anthropic(String stop, String text) {
		String content = stop.equals("refusal") ? ""
				: "{\"type\":\"text\",\"text\":%s}".formatted(JSON.writeValueAsString(text));
		return new Response(200, """
				{"id":"m","type":"message","role":"assistant","model":"claude-haiku-5-5","content":[%s],
				"stop_reason":"%s","usage":{"input_tokens":900,"output_tokens":80}}""".formatted(content, stop));
	}

	static Response anthropicError(int status, String type) {
		return new Response(status, """
				{"type":"error","error":{"type":"%s","message":"invalid bearer token: test-anthropic-key"}}""".formatted(type));
	}

	/** An answer of Ollama. "stop" is "length" when it had to stop early. */
	static Response ollama(String stop, String text) {
		return new Response(200, """
				{"model":"qwen2.5:3b","created_at":"2026-12-30T00:00:00Z","message":{"role":"assistant","content":%s},
				"done":true,"done_reason":"%s","prompt_eval_count":4300,"eval_count":60}"""
				.formatted(JSON.writeValueAsString(text), stop));
	}

	static Response ollamaError(int status) {
		return new Response(status, "{\"error\":\"about: Câu hỏi riêng\"}");
	}

	static Response error(int status, String code) {
		return new Response(status, """
				{"error":{"code":"%s","type":"x","message":"Incorrect API key provided: test-ai-key"}}""".formatted(code));
	}

	private static void sleep(long milliseconds) {
		try {
			Thread.sleep(milliseconds);
		}
		catch (InterruptedException e) {
			throw new IllegalStateException(e);
		}
	}

	/** The rules, the store and the books that the AI got with the only request. */
	String instructions() {
		return requests.getLast().path("instructions").asString();
	}
}
