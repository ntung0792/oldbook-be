package com.oldbook.knowledge;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.oldbook.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Books, their texts and their vectors stay equal when several things happen at the same moment. */
@IntegrationTest
class KnowledgeSyncTest {

	private static final FakeEmbeddingService SERVICE = new FakeEmbeddingService();

	@DynamicPropertySource
	static void settings(DynamicPropertyRegistry registry) {
		registry.add("embedding.provider", () -> "openai");
		registry.add("embedding.batch-timeout", () -> "10s");
		// Started by hand, so nothing happens between two steps of a test.
		registry.add("embedding.check-every", () -> "1h");
		registry.add("chat.openai.key", () -> "test-ai-key");
		registry.add("chat.openai.url", () -> SERVICE.url() + "/v1");
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	JsonMapper json;

	@Autowired
	TransactionTemplate transaction;

	@Autowired
	EmbeddingTask task;

	@Autowired
	KnowledgeUpdates updates;

	@Autowired
	ConfigurableApplicationContext server;

	@Autowired
	ScheduledAnnotationBeanPostProcessor schedule;

	private long category;

	@BeforeEach
	void prepare() {
		SERVICE.reset();
		empty();
		category = category("Văn học");
	}

	@AfterEach
	void empty() {
		for (String table : List.of("book_photo", "book", "category", "knowledge_document")) {
			jdbc.sql("DELETE FROM " + table).update();
		}
		jdbc.sql("UPDATE store_setting SET policies = NULL").update();
	}

	// The owner changes something while the service makes the vectors

	@Test
	void theOwnerChangesABook() {
		long id = add("Số đỏ");
		duringRequest(1, () -> change(id, "Giông tố", "Hay."));
		task.work();
		assertRight(id, "Giông tố");
		assertThat(titlesSent()).containsExactly("Số đỏ", "Giông tố");
	}

	@Test
	void theOwnerChangesABookSeveralTimes() {
		long id = add("A");
		duringRequest(1, () -> {
			change(id, "B", "Hay.");
			change(id, "C", "Hay.");
		});
		task.work();
		assertRight(id, "C");
		assertThat(titlesSent()).containsExactly("A", "C");
	}

	@Test
	void theOwnerTakesAChangeBack() {
		long id = add("A");
		duringRequest(1, () -> {
			change(id, "B", "Hay.");
			change(id, "A", "Hay.");
		});
		task.work();
		assertRight(id, "A");
	}

	@Test
	void theOwnerDeletesBooks() {
		long deleted = add("Số đỏ");
		long stays = add("Giông tố");
		duringRequest(1, () -> delete(deleted));
		task.work();
		assertThat(jdbc.sql("SELECT book_id FROM knowledge_document").query(Long.class).list()).containsExactly(stays);
		assertRight(stays, "Giông tố");
	}

	// Somebody changes the database directly

	@Test
	void theStartRepairsWhatWasChangedWithSql() {
		long title = add("Số đỏ");
		long description = add("Vỡ đê");
		long moved = add("Vũ trụ");
		long unchanged = add("Làm đĩ");
		task.work();
		SERVICE.reset();
		jdbc.sql("UPDATE book SET title = 'Giông tố' WHERE id = ?").param(title).update();
		jdbc.sql("UPDATE book SET description = 'Mới' WHERE id = ?").param(description).update();
		jdbc.sql("UPDATE book SET category_id = ? WHERE id = ?").params(category("Khoa học"), moved).update();
		jdbc.sql("UPDATE book SET price = 5, quantity = 9 WHERE id = ?").param(unchanged).update();
		long added = jdbc.sql("""
				INSERT INTO book (title, author, category_id, condition, price, quantity, visible, search_text)
				VALUES ('Lều chõng', 'Ngô Tất Tố', ?, 'GOOD', 1000, 1, true, 'x') RETURNING id""").param(category)
				.query(Long.class).single();

		server.publishEvent(new ApplicationReadyEvent(new SpringApplication(), new String[0], server, Duration.ZERO));
		task.work();

		assertRight(title, "Giông tố");
		assertRight(added, "Lều chõng");
		assertThat(content(description)).endsWith("\nMới");
		assertThat(content(moved)).contains("Danh mục: Khoa học");
		assertThat(titlesSent()).containsExactlyInAnyOrder("Giông tố", "Vỡ đê", "Vũ trụ", "Lều chõng");
	}

	@Test
	void theComparisonIsRepeatedEveryDay() {
		assertThat(schedule.getScheduledTasks()).extracting(ScheduledTask::getTask)
				.filteredOn(planned -> planned.toString().endsWith("KnowledgeUpdates.compare")).singleElement()
				.isInstanceOfSatisfying(FixedDelayTask.class,
						planned -> assertThat(planned.getIntervalDuration()).isEqualTo(Duration.ofDays(1)));
	}

	// Many texts are changed while the owner deletes books

	@Test
	void theOwnerDeletesBooksWhileFailedTextsAreTriedAgain() throws Exception {
		deleteDuring(updates::compare, "UPDATE knowledge_document SET status = 'FAILED', attempts = 8");
	}

	@Test
	void theOwnerDeletesBooksWhileTheModelChanges() throws Exception {
		deleteDuring(task::removeOtherModels, """
				UPDATE knowledge_document SET status = 'READY', embedding_model = 'other',
				    embedding = array_fill(1, ARRAY[1024])::vector""");
	}

	@Test
	void keepsNoVectorOfAnotherModelEvenIfItsTextWasLocked() {
		long id = add("Số đỏ");
		task.work();
		jdbc.sql("UPDATE knowledge_document SET embedding_model = 'other'").update();
		transaction.executeWithoutResult(status -> {
			jdbc.sql("SELECT id FROM knowledge_document FOR UPDATE").query(Long.class).list();
			CompletableFuture.runAsync(task::removeOtherModels).orTimeout(5, TimeUnit.SECONDS).join();
		});
		assertThat(jdbc.sql("SELECT embedding_model FROM knowledge_document").query(String.class).single())
				.isEqualTo("other");
		task.work();
		assertRight(id, "Số đỏ");
		assertThat(jdbc.sql("SELECT embedding_model FROM knowledge_document").query(String.class).single())
				.isEqualTo("openai/text-embedding-3-large/1024");
	}

	/**
	 * The texts are saved in the opposite order of their books and each change takes a moment. So without care, the
	 * deletion and the other change each wait for a text that the other one has.
	 */
	private void deleteDuring(Runnable change, String state) throws Exception {
		List<Long> books = List.of(add("A"), add("B"), add("C"));
		jdbc.sql("DELETE FROM knowledge_document").update();
		for (long id : books.reversed()) {
			// One after the other, so this is also their order in the table.
			server.getBean(KnowledgeDocuments.class).updateBooks(List.of(id));
		}
		jdbc.sql(state).update();
		jdbc.sql("""
				CREATE FUNCTION wait_a_moment() RETURNS trigger LANGUAGE plpgsql AS
				'BEGIN PERFORM pg_sleep(0.3); RETURN CASE TG_OP WHEN ''DELETE'' THEN OLD ELSE NEW END; END'""").update();
		jdbc.sql("""
				CREATE TRIGGER slow BEFORE UPDATE OR DELETE ON knowledge_document
				FOR EACH ROW EXECUTE FUNCTION wait_a_moment()""").update();
		try {
			var changing = CompletableFuture.runAsync(change);
			Thread.sleep(100);
			var deleting = CompletableFuture.runAsync(() -> delete(books.toArray(Long[]::new)));
			deleting.get(20, TimeUnit.SECONDS);
			changing.get(20, TimeUnit.SECONDS);
		}
		finally {
			jdbc.sql("DROP FUNCTION wait_a_moment() CASCADE").update();
		}
		assertThat(jdbc.sql("SELECT count(*) FROM book").query(Integer.class).single()).isZero();
		assertThat(jdbc.sql("SELECT count(*) FROM knowledge_document").query(Integer.class).single()).isZero();
	}

	private static void duringRequest(int number, Runnable change) {
		AtomicInteger requests = new AtomicInteger();
		SERVICE.behavior = texts -> {
			if (requests.incrementAndGet() == number) {
				change.run();
			}
			return 200;
		};
	}

	private static List<String> titlesSent() {
		return SERVICE.requests.stream().flatMap(List::stream).map(text -> text.lines().findFirst().orElseThrow())
				.toList();
	}

	/** The text of the book, with the vector of exactly this text. */
	private void assertRight(long bookId, String title) {
		assertThat(content(bookId)).startsWith(title + "\n");
		assertThat(jdbc.sql("""
				SELECT status = 'READY' AND embedding = cast(:vector AS vector) FROM knowledge_document WHERE book_id = :id
				""").param("vector", FakeEmbeddingService.vector(content(bookId))).param("id", bookId)
				.query(Boolean.class).single()).isTrue();
	}

	private String content(long bookId) {
		return jdbc.sql("SELECT content FROM knowledge_document WHERE book_id = ?").param(bookId).query(String.class)
				.single();
	}

	private long category(String name) {
		return jdbc.sql("INSERT INTO category (name) VALUES (?) RETURNING id").param(name).query(Long.class).single();
	}

	private long add(String title) {
		send("POST", "/books", input(title, "Hay."));
		return jdbc.sql("SELECT max(id) FROM book").query(Long.class).single();
	}

	private void change(long id, String title, String description) {
		Map<String, Object> input = input(title, description);
		input.put("loadedQuantity", 1);
		send("PUT", "/books/" + id, input);
	}

	private void delete(Long... ids) {
		send("POST", "/books/deletion", Map.of("ids", ids));
	}

	private Map<String, Object> input(String title, String description) {
		UUID photo = UUID.randomUUID();
		jdbc.sql("INSERT INTO book_photo (id) VALUES (?)").param(photo).update();
		return new HashMap<>(Map.of("title", title, "author", "Vũ Trọng Phụng", "categoryId", category, "condition",
				"GOOD", "price", 45_000, "quantity", 1, "visible", true, "description", description, "photoIds",
				List.of(photo.toString())));
	}

	private void send(String method, String path, Object body) {
		try {
			mvc.perform(MockMvcRequestBuilders.request(HttpMethod.valueOf(method), "/api/admin" + path)
					.with(user("owner").roles("OWNER")).with(csrf()).contentType(MediaType.APPLICATION_JSON)
					.content(json.writeValueAsString(body))).andExpect(status().is2xxSuccessful());
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}
}
