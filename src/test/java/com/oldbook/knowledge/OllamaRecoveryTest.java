package com.oldbook.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import com.oldbook.IntegrationTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

/** Texts that failed because Ollama was away get their vectors soon after it works again, without a restart. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class OllamaRecoveryTest {

	private static final FakeEmbeddingService SERVICE = new FakeEmbeddingService();
	/** What the server sends to find out whether the model works. */
	private static final List<String> CHECK = List.of("sách");

	@DynamicPropertySource
	static void settings(DynamicPropertyRegistry registry) {
		registry.add("embedding.provider", () -> "ollama");
		registry.add("embedding.batch-timeout", () -> "2s");
		registry.add("embedding.check-every", () -> "1h");
		registry.add("chat.ollama.url", SERVICE::url);
	}

	@Autowired
	JdbcClient jdbc;

	@Autowired
	EmbeddingQueue queue;

	@Autowired
	Embeddings embeddings;

	private EmbeddingTask task;

	@BeforeEach
	void prepare() {
		SERVICE.reset();
		empty();
		ReflectionTestUtils.setField(embeddings, "loaded", false);
		task = new EmbeddingTask(queue, embeddings, new SimpleMeterRegistry());
	}

	@AfterEach
	void empty() {
		jdbc.sql("DELETE FROM knowledge_document").update();
	}

	@Test
	void triesFailedTextsAgainWhenOllamaWorksAgain(CapturedOutput output) {
		add("Đổi trả");
		task.work();
		add("Giao hàng");
		SERVICE.behavior = texts -> 404;
		failUntilTheEnd();
		assertThat(states()).containsExactly("READY1", "FAILED8");

		later(11);
		assertThat(states()).containsExactly("READY1", "FAILED8");

		SERVICE.reset();
		later(9);
		assertThat(SERVICE.requests).isEmpty();
		assertThat(states()).containsExactly("READY1", "FAILED8");

		later(1);
		assertThat(SERVICE.requests).containsExactly(CHECK, List.of("Giao hàng"));
		assertThat(states()).containsExactly("READY1", "READY1");
		assertThat(output).contains("works again. 1 failed texts are tried again.")
				.doesNotContain("Giao hàng");

		later(11);
		assertThat(SERVICE.requests).hasSize(2);
	}

	@Test
	void triesFailedTextsAgainWhenTheModelCouldNotBeLoaded() {
		addFailed("Giao hàng");
		SERVICE.behavior = texts -> 404;
		later(11);
		assertThat(SERVICE.requests).containsExactly(CHECK);
		assertThat(states()).containsExactly("FAILED8");
		SERVICE.reset();
		later(11);
		assertThat(states()).containsExactly("READY1");
	}

	/** An error 500 can also be the fault of a text. Only the check shows that Ollama has the problem. */
	@Test
	void noticesAnOutageWithTheCheck() {
		task.work();
		addFailed("Giao hàng");
		SERVICE.behavior = texts -> 500;
		later(11);
		assertThat(states()).containsExactly("FAILED8");
		SERVICE.reset();
		later(11);
		assertThat(states()).containsExactly("READY1");
	}

	@Test
	void doesNotTryRefusedTextsForever() {
		add("Đổi trả");
		add("Bad");
		SERVICE.behavior = texts -> texts.contains("Bad") ? 500 : 200;
		failUntilTheEnd();
		SERVICE.requests.clear();
		later(11);
		later(11);
		assertThat(SERVICE.requests).containsExactly(CHECK, CHECK);
		assertThat(states()).containsExactly("READY1", "FAILED8");
	}

	@Test
	void forgetsAShortOutage() {
		add("Đổi trả");
		SERVICE.behavior = texts -> 404;
		task.work();
		SERVICE.reset();
		due();
		later(2);
		assertThat(states()).containsExactly("READY1");
		addFailed("Bad");
		later(11);
		assertThat(states()).containsExactly("READY1", "FAILED8");
	}

	@Test
	void checksNothingWithoutFailedTexts() {
		add("Đổi trả");
		task.work();
		SERVICE.requests.clear();
		later(11);
		assertThat(SERVICE.requests).isEmpty();
	}

	private void failUntilTheEnd() {
		for (int i = 0; i < EmbeddingQueue.MOST_ATTEMPTS; i++) {
			due();
			later(2);
		}
	}

	private void due() {
		jdbc.sql("UPDATE knowledge_document SET next_attempt_at = now() WHERE status = 'WAITING'").update();
	}

	/** Instead of waiting, moves the times that the task remembers into the past. */
	private void later(int minutes) {
		for (String field : List.of("pausedUntil", "nextCheck")) {
			Instant time = (Instant) ReflectionTestUtils.getField(task, field);
			if (!Instant.MIN.equals(time)) {
				ReflectionTestUtils.setField(task, field, time.minusSeconds(minutes * 60L));
			}
		}
		task.measure();
		task.work();
	}

	private void add(String text) {
		jdbc.sql("""
				INSERT INTO knowledge_document (kind, part, content, content_hash, words)
				SELECT 'POLICY', count(*), :text, :text, to_tsvector('simple', :text) FROM knowledge_document""").param("text", text).update();
	}

	private void addFailed(String text) {
		add(text);
		jdbc.sql("UPDATE knowledge_document SET status = 'FAILED', attempts = 8 WHERE content = ?").param(text).update();
	}

	private List<String> states() {
		return jdbc.sql("SELECT status || attempts FROM knowledge_document ORDER BY part").query(String.class).list();
	}
}
