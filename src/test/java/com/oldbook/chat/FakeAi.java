package com.oldbook.chat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Answers on this computer in the form of OpenAI's Responses API, and remembers what it was asked. */
final class FakeAi {

	record Response(int status, String body) {
	}

	private static final JsonMapper JSON = new JsonMapper();

	final List<JsonNode> requests = new CopyOnWriteArrayList<>();
	final List<String> keys = new CopyOnWriteArrayList<>();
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
		server.createContext("/v1/responses", exchange -> {
			keys.add(exchange.getRequestHeaders().getFirst("Authorization"));
			requests.add(JSON.readTree(exchange.getRequestBody().readAllBytes()));
			Response response = next.get();
			byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(response.status(), body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.start();
	}

	String url() {
		return "http://localhost:" + server.getAddress().getPort() + "/v1/responses";
	}

	void reset() {
		requests.clear();
		keys.clear();
		answers("Chào bạn!");
	}

	void does(Supplier<Response> action) {
		next = action;
	}

	void answers(String answer, Long... bookIds) {
		does(() -> reply(answer, bookIds));
	}

	static Response reply(String answer, Long... bookIds) {
		return text(JSON.writeValueAsString(new AiService.Reply(answer, List.of(bookIds))));
	}

	/** A complete answer with this text, which can be wrong. */
	static Response text(String text) {
		return new Response(200, """
				{"status":"completed","output":[{"type":"reasoning","summary":[]},
				{"type":"message","role":"assistant","status":"completed",
				"content":[{"type":"output_text","text":%s,"annotations":[]}]}],
				"usage":{"input_tokens":7000,"input_tokens_details":{"cached_tokens":6000},"output_tokens":150}}"""
				.formatted(JSON.writeValueAsString(text)));
	}

	static Response error(int status, String code) {
		return new Response(status, """
				{"error":{"code":"%s","type":"x","message":"Incorrect API key provided: test-ai-key"}}""".formatted(code));
	}

	/** The rules, the store and the books that the AI got with the only request. */
	String instructions() {
		return requests.getLast().path("instructions").asString();
	}
}
