package com.oldbook.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.oldbook.IntegrationTest;
import com.oldbook.knowledge.EmbeddingQueue.Waiting;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

/** The task is started by hand here, so nothing happens between two steps of a test. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class EmbeddingTaskTest {

	private static final FakeEmbeddingService SERVICE = new FakeEmbeddingService();
	private static final String MODEL = "openai/text-embedding-3-large/1024";

	@DynamicPropertySource
	static void settings(DynamicPropertyRegistry registry) {
		registry.add("embedding.provider", () -> "openai");
		registry.add("embedding.batch-timeout", () -> "2s");
		registry.add("embedding.check-every", () -> "1h");
		registry.add("chat.openai.key", () -> "test-ai-key");
		registry.add("chat.openai.url", () -> SERVICE.url() + "/v1");
	}

	@Autowired
	JdbcClient jdbc;

	@Autowired
	EmbeddingQueue queue;

	@Autowired
	Embeddings embeddings;

	@Autowired
	KnowledgeDocuments documents;

	@Autowired
	KnowledgeUpdates updates;

	private SimpleMeterRegistry measurements;
	private EmbeddingTask task;
	private long category;

	@BeforeEach
	void prepare() {
		SERVICE.reset();
		empty();
		category = jdbc.sql("INSERT INTO category (name) VALUES ('Văn học') RETURNING id").query(Long.class).single();
		task = newTask();
	}

	/** Without the pause of the one before, like after a restart. */
	private EmbeddingTask newTask() {
		measurements = new SimpleMeterRegistry();
		return new EmbeddingTask(queue, embeddings, measurements);
	}

	@AfterEach
	void empty() {
		for (String table : List.of("book", "category", "knowledge_document")) {
			jdbc.sql("DELETE FROM " + table).update();
		}
		jdbc.sql("UPDATE store_setting SET policies = NULL").update();
	}

	@Test
	void givesEachTextItsVector() {
		addBooks(70);
		task.work();
		assertAllReady(70);
		assertThat(SERVICE.requests).extracting(List::size).containsExactly(32, 32, 6);
		assertThat(SERVICE.bodies.getFirst().path("model").asString()).isEqualTo("text-embedding-3-large");
		assertThat(SERVICE.bodies.getFirst().path("dimensions").asInt()).isEqualTo(1_024);
	}

	@Test
	void asksForNothingWhenAllTextsHaveAVector() {
		addBooks(3);
		task.work();
		SERVICE.reset();
		task = newTask();
		task.removeOtherModels();
		updates.compare();
		task.work();
		assertThat(SERVICE.requests).isEmpty();
	}

	@Test
	void givesAChangedTextANewVector() {
		addBooks(2);
		task.work();
		SERVICE.reset();
		changeTitle("Sách 1", "Giông tố");
		task.work();
		assertThat(SERVICE.requests).singleElement().satisfies(texts -> assertThat(texts).singleElement().asString()
				.startsWith("Giông tố"));
		assertAllReady(2);
	}

	// Stops, repetitions and changes in between

	@Test
	void continuesAfterTheServerStoppedInTheMiddle() {
		addBooks(3);
		assertThat(queue.take(32)).hasSize(3);
		// Here the server stops. The next one does not know that somebody was working on them.
		task = newTask();
		task.work();
		assertThat(SERVICE.requests).isEmpty();
		assertThat(jdbc.sql("SELECT max(next_attempt_at) <= now() + interval '5 minutes' FROM knowledge_document")
				.query(Boolean.class).single()).isTrue();

		makeDue();
		task.work();
		assertAllReady(3);
	}

	@Test
	void doesTheSameWorkTwiceWithoutHarm() {
		addBooks(1);
		Waiting document = queue.take(1).getFirst();
		queue.save(document, ones(), MODEL);
		String saved = rows();
		queue.save(document, twos(), MODEL);
		assertThat(queue.fail(document)).isFalse();
		assertThat(rows()).isEqualTo(saved);
	}

	@Test
	void sharesTheWorkWhenItRunsTwiceAtTheSameMoment() throws Exception {
		addBooks(100);
		SERVICE.behavior = texts -> {
			sleep(50);
			return 200;
		};
		List<CompletableFuture<Void>> both = Stream.of(newTask(), newTask())
				.map(one -> CompletableFuture.runAsync(one::work)).toList();
		for (var one : both) {
			one.get(20, TimeUnit.SECONDS);
		}
		assertAllReady(100);
		assertThat(SERVICE.requests.stream().flatMap(List::stream)).hasSize(100).doesNotHaveDuplicates();
	}

	@Test
	void throwsAwayTheVectorOfATextThatChangedInTheMeantime() {
		addBooks(2);
		SERVICE.behavior = texts -> {
			if (texts.size() == 2) {
				changeTitle("Sách 1", "Giông tố");
			}
			return 200;
		};
		task.work();
		assertAllReady(2);
		assertThat(SERVICE.requests).extracting(List::size).containsExactly(2, 1);
	}

	// Failures

	@Test
	void triesEightTimesWithLongerAndLongerPauses(CapturedOutput output) {
		addBooks(2);
		SERVICE.behavior = texts -> 401;
		for (int attempt = 1; attempt <= 8; attempt++) {
			task = newTask();
			task.work();
			assertThat(SERVICE.requests).hasSize(attempt);
			assertThat(jdbc.sql("SELECT DISTINCT status || attempts FROM knowledge_document").query(String.class)
					.single()).isEqualTo((attempt < 8 ? "WAITING" : "FAILED") + attempt);
			assertThat(jdbc.sql("""
					SELECT max(abs(extract(epoch FROM next_attempt_at - now()) - 60 * attempts * attempts))
					FROM knowledge_document""").query(Double.class).single()).isLessThan(30);
			// Not due yet
			newTask().work();
			assertThat(SERVICE.requests).hasSize(attempt);
			makeDue();
		}
		task = newTask();
		task.work();
		assertThat(SERVICE.requests).hasSize(8);
		assertThat(output).contains("has no vector after 8 attempts: status 401")
				.doesNotContain("test-ai-key").doesNotContain("Sách 1");

		// The next comparison starts again, and now the service works.
		SERVICE.behavior = texts -> 200;
		updates.compare();
		newTask().work();
		assertAllReady(2);
	}

	@Test
	void startsAgainAtOnceWithANewText() {
		addBooks(1);
		jdbc.sql("UPDATE knowledge_document SET status = 'FAILED', attempts = 8, next_attempt_at = now() + interval '1 h'")
				.update();
		changeTitle("Sách 1", "Giông tố");
		task.work();
		assertAllReady(1);
	}

	@Test
	void pausesForAMinuteWhenTheServiceHasAProblem() {
		addBooks(40);
		SERVICE.behavior = texts -> 429;
		task.work();
		makeDue();
		task.work();
		assertThat(SERVICE.requests).hasSize(1);
	}

	@ParameterizedTest
	@ValueSource(ints = { 400, 500 })
	void doesNotLetOneBadTextStopTheOthers(int status, CapturedOutput output) {
		addBooks(10);
		SERVICE.behavior = texts -> texts.stream().anyMatch(text -> text.startsWith("Sách 4\n")) ? status : 200;
		task.work();
		assertThat(SERVICE.requests).hasSize(11);
		assertThat(jdbc.sql("SELECT split_part(content, chr(10), 1) || attempts FROM knowledge_document WHERE status <> 'READY'")
				.query(String.class).list()).containsExactly("Sách 41");
		assertThat(output).contains(": status " + status).doesNotContain("Sách 4");
	}

	@Test
	void stopsAskingOneByOneWhenEveryTextIsRefused() {
		addBooks(20);
		SERVICE.behavior = texts -> 500;
		task.work();
		assertThat(SERVICE.requests).hasSize(4);
		assertThat(jdbc.sql("SELECT DISTINCT status || attempts FROM knowledge_document").query(String.class).list())
				.containsExactly("WAITING1");
	}

	@Test
	void asksOneByOneWhenAGroupIsTooSlow() {
		addBooks(3);
		SERVICE.behavior = texts -> {
			sleep(texts.size() > 1 ? 3_000 : 0);
			return 200;
		};
		task.work();
		assertAllReady(3);
	}

	@Test
	void refusesVectorsOfAnotherLength(CapturedOutput output) {
		addBooks(1);
		SERVICE.length = 768;
		task.work();
		assertThat(jdbc.sql("SELECT status || attempts FROM knowledge_document").query(String.class).single())
				.isEqualTo("WAITING1");
		assertThat(output).contains("vector with 768 numbers");
	}

	@Test
	void makesAllVectorsAgainWithAnotherModel() {
		addBooks(2);
		task.work();
		jdbc.sql("UPDATE knowledge_document SET embedding_model = 'ollama/bge-m3/1024'").update();
		task.removeOtherModels();
		assertThat(jdbc.sql("SELECT count(*) FROM knowledge_document WHERE embedding IS NOT NULL").query(Integer.class)
				.single()).isZero();
		task.work();
		assertAllReady(2);
	}

	/** The quick recovery is only for Ollama. */
	@Test
	void leavesFailedTextsOfOpenAiToTheComparison() {
		addBooks(1);
		SERVICE.behavior = texts -> 404;
		task.work();
		jdbc.sql("UPDATE knowledge_document SET status = 'FAILED', attempts = 8").update();
		SERVICE.reset();
		ReflectionTestUtils.setField(task, "pausedUntil", Instant.MIN);
		task.measure();
		task.work();
		assertThat(SERVICE.requests).isEmpty();
		updates.compare();
		task.work();
		assertAllReady(1);
	}

	// Measurements

	@Test
	void showsWhatIsWaiting(CapturedOutput output) {
		addBooks(3);
		jdbc.sql("UPDATE knowledge_document SET waiting_since = now() - interval '59 minutes'").update();
		jdbc.sql("UPDATE knowledge_document SET status = 'FAILED' WHERE content LIKE 'Sách 3%'").update();
		task.measure();
		assertThat(measurements.get("knowledge.documents").tag("status", "waiting").gauge().value()).isEqualTo(2);
		assertThat(measurements.get("knowledge.documents").tag("status", "failed").gauge().value()).isEqualTo(1);
		assertThat(measurements.get("knowledge.documents.oldest.waiting").gauge().value()).isBetween(3_540.0, 3_580.0);
		assertThat(output).doesNotContain("wait for a vector");

		jdbc.sql("UPDATE knowledge_document SET waiting_since = now() - interval '61 minutes'").update();
		task.measure();
		task.measure();
		assertThat(output.toString().split("2 texts wait for a vector, the oldest for 61 minutes", -1)).hasSize(2);
	}

	@Test
	void failedAttemptsDoNotMakeATextLookNew() {
		addBooks(1);
		jdbc.sql("UPDATE knowledge_document SET waiting_since = now() - interval '2 hours'").update();
		SERVICE.behavior = texts -> 503;
		task.work();
		assertThat(queue.state().oldest()).isGreaterThan(Duration.ofMinutes(119));
		changeTitle("Sách 1", "Giông tố");
		assertThat(queue.state().oldest()).isLessThan(Duration.ofMinutes(1));
	}

	private void addBooks(int number) {
		IntStream.rangeClosed(1, number).forEach(i -> jdbc.sql("""
				INSERT INTO book (title, author, category_id, condition, price, quantity, visible, search_text)
				VALUES (?, 'Tác giả', ?, 'GOOD', 1000, 1, true, 'sach')""").params("Sách " + i, category).update());
		updates.compare();
	}

	private void changeTitle(String from, String to) {
		long id = jdbc.sql("UPDATE book SET title = ? WHERE title = ? RETURNING id").params(to, from)
				.query(Long.class).single();
		documents.updateBooks(List.of(id));
	}

	private void makeDue() {
		jdbc.sql("UPDATE knowledge_document SET next_attempt_at = now() - interval '1 second' WHERE status = 'WAITING'")
				.update();
	}

	private void assertAllReady(int number) {
		record Row(String status, String content, String model, String vector) {
		}
		List<Row> rows = jdbc.sql("""
				SELECT status, content, embedding_model AS model, embedding::text AS vector FROM knowledge_document
				""").query(Row.class).list();
		assertThat(rows).hasSize(number).allSatisfy(row -> {
			assertThat(row.status()).isEqualTo("READY");
			assertThat(row.model()).isEqualTo(MODEL);
			assertThat(numbers(row.vector())).isEqualTo(numbers(FakeEmbeddingService.vector(row.content())));
		});
	}

	private static List<Float> numbers(String vector) {
		return Stream.of(vector.substring(1, vector.length() - 1).split(",")).map(Float::valueOf)
				.map(number -> number == 0 ? 0f : number).toList();
	}

	private String rows() {
		return jdbc.sql("SELECT string_agg(xmin || t::text, ';' ORDER BY id) FROM knowledge_document t")
				.query(String.class).single();
	}

	private static float[] ones() {
		float[] vector = new float[1_024];
		Arrays.fill(vector, 1);
		return vector;
	}

	private static float[] twos() {
		float[] vector = ones();
		vector[0] = 2;
		return vector;
	}

	private static void sleep(long milliseconds) {
		try {
			Thread.sleep(milliseconds);
		}
		catch (InterruptedException e) {
			throw new IllegalStateException(e);
		}
	}
}
