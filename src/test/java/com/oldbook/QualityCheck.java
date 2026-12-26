package com.oldbook;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Asks the fixed questions in quality/questions.json about the sample books and writes
 * target/quality.md. Uses the stand-in unless QUALITY_REAL=yes, which COSTS MONEY and needs
 * OPENAI_API_KEY. See the README.
 */
class QualityCheck {

	record Turn(String role, String text) {
	}

	record Question(String question, List<Turn> history, List<String> anyOf, List<String> noneOf, List<String> outcomes,
			Long maxPrice) {
	}

	static void run() throws Exception {
		boolean real = "yes".equals(System.getenv("QUALITY_REAL"));
		System.setProperty("DB_PASSWORD", "provided-by-testcontainers");
		System.setProperty("ADMIN_USERNAME", "admin");
		System.setProperty("ADMIN_PASSWORD_HASH", "from the test settings");
		System.setProperty("server.port", "0");
		System.setProperty("demo.books", "true");
		System.setProperty("assistant.sync-interval", "1s");
		System.setProperty("assistant.questions-per-minute", "1000");
		if (real) {
			System.setProperty("real-openai", "true");
			System.setProperty("assistant.api-key", System.getenv("OPENAI_API_KEY"));
			System.setProperty("assistant.timeout", "25s");
			System.setProperty("assistant.max-distance", System.getenv().getOrDefault("MAX_DISTANCE", "0.75"));
			System.setProperty("assistant.monthly-limit-usd", "0.50");
		}
		var context = SpringApplication.from(OldBookApplication::main).with(TestcontainersConfiguration.class).run()
				.getApplicationContext();
		int failed = 1;
		try {
			failed = check((ServletWebServerApplicationContext) context, real);
		}
		finally {
			SpringApplication.exit(context);
		}
		System.exit(real && failed > 0 ? 1 : 0);
	}

	private static int check(ServletWebServerApplicationContext context, boolean real) throws Exception {
		JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
		JsonMapper json = context.getBean(JsonMapper.class);
		RestClient http = RestClient.create("http://localhost:" + context.getWebServer().getPort());
		for (int i = 0; i < 60 && waiting(jdbc) > 0; i++) {
			Thread.sleep(1000);
		}
		BigDecimal preparation = spent(jdbc);
		List<Question> questions = json.readValue(new ClassPathResource("quality/questions.json").getContentAsByteArray(),
				new TypeReference<>() {
				});

		StringBuilder report = new StringBuilder("# Chatbot check with ").append(real ? "OpenAI" : "the STAND-IN (says nothing about quality)")
				.append("\n\nBooks not prepared: ").append(waiting(jdbc)).append("\n\n| # | Question | Outcome | Books | Seconds | Result |\n|---|---|---|---|---|---|\n");
		int failed = 0;
		int number = 0;
		for (Question question : questions) {
			long start = System.nanoTime();
			JsonNode reply = http.post().uri("/api/chat").contentType(MediaType.APPLICATION_JSON)
					.body(Map.of("message", question.question(), "history", question.history())).retrieve().body(JsonNode.class);
			double seconds = (System.nanoTime() - start) / 1e9;
			String problem = problem(question, reply, jdbc);
			failed += problem.isEmpty() ? 0 : 1;
			report.append("| %d | %s | %s | %s | %.1f | %s |\n".formatted(++number, question.question(),
					reply.get("outcome").asString(), String.join("; ", titles(reply)), seconds, problem.isEmpty() ? "PASS" : problem));
			reply.get("books").forEach(item -> report.append("| | | | ").append(item.at("/book/title").asString()).append(": ")
					.append(item.get("reason").asString("").replace("|", "/")).append(" | | |\n"));
		}
		BigDecimal asked = spent(jdbc).subtract(preparation);
		report.append("\nPassed: ").append(questions.size() - failed).append(" of ").append(questions.size())
				.append("\nCost of preparing the books: USD ").append(preparation.toPlainString())
				.append("\nCost per question: USD ").append(asked.divide(BigDecimal.valueOf(questions.size()), 6, java.math.RoundingMode.HALF_UP).toPlainString())
				.append("\nUsage: ").append(jdbc.queryForList("select * from ai_usage")).append('\n');
		Files.writeString(Path.of("target/quality.md"), report);
		System.out.println(report);
		return failed;
	}

	private static String problem(Question question, JsonNode reply, JdbcTemplate jdbc) {
		List<String> titles = titles(reply);
		StringBuilder problem = new StringBuilder();
		if (!question.outcomes().isEmpty() && !question.outcomes().contains(reply.get("outcome").asString())) {
			problem.append("expected ").append(question.outcomes()).append(". ");
		}
		if (!question.anyOf().isEmpty() && titles.stream().noneMatch(question.anyOf()::contains)) {
			problem.append("none of ").append(question.anyOf()).append(". ");
		}
		if (titles.stream().anyMatch(question.noneOf()::contains)) {
			problem.append("suggested ").append(question.noneOf()).append(". ");
		}
		for (JsonNode item : reply.get("books")) {
			JsonNode book = item.get("book");
			if (question.maxPrice() != null && book.get("priceVnd").asLong() > question.maxPrice()) {
				problem.append("too expensive. ");
			}
			if (jdbc.queryForObject("select count(*) from book where id = ? and title = ? and price_vnd = ? and status = 'AVAILABLE'",
					Integer.class, book.get("id").asLong(), book.get("title").asString(), book.get("priceVnd").asLong()) != 1) {
				problem.append("NOT A REAL AVAILABLE BOOK. ");
			}
		}
		return problem.toString().strip();
	}

	private static List<String> titles(JsonNode reply) {
		return reply.get("books").valueStream().map(item -> item.at("/book/title").asString()).toList();
	}

	private static int waiting(JdbcTemplate jdbc) {
		return jdbc.queryForObject("select count(*) from book where status = 'AVAILABLE' and embedding is null", Integer.class);
	}

	private static BigDecimal spent(JdbcTemplate jdbc) {
		return jdbc.queryForObject("select coalesce(sum(cost_usd), 0) from ai_usage", BigDecimal.class);
	}
}
