package com.oldbook.knowledge;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import com.oldbook.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
class KnowledgeUpdatesTest {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	JsonMapper json;

	@Autowired
	TransactionTemplate transaction;

	@Autowired
	KnowledgeUpdates updates;

	@Autowired
	KnowledgeDocuments documents;

	private long category;

	@BeforeEach
	void prepare() {
		empty();
		category = category("Văn học");
	}

	@AfterEach
	void empty() {
		for (String table : List.of("order_event", "order_item", "orders", "book_photo", "book", "category",
				"knowledge_document")) {
			jdbc.sql("DELETE FROM " + table).update();
		}
		jdbc.sql("UPDATE store_setting SET policies = NULL, phone = NULL, delivery_fee = NULL").update();
	}

	// Changes by the owner

	@Test
	void writesTheDocumentOfANewBook() throws Exception {
		long id = add("Số đỏ");
		assertThat(contents(id)).containsExactly("Số đỏ\nTác giả: Vũ Trọng Phụng\nDanh mục: Văn học\nHay.");
		assertThat(jdbc.sql("SELECT status || attempts FROM knowledge_document").query(String.class).single())
				.isEqualTo("WAITING0");
		assertThat(jdbc.sql("""
				SELECT ts_rank(words, to_tsquery('simple', 'phung')) > ts_rank(words, to_tsquery('simple', 'hay'))
				FROM knowledge_document""").query(Boolean.class).single()).isTrue();
	}

	@Test
	void replacesTheTextAndRemovesTheVectorOfAChangedBook() throws Exception {
		long id = add("Số đỏ");
		giveVectors();
		change(id, "title", "Giông tố").andExpect(status().is2xxSuccessful());
		assertThat(contents(id)).singleElement().asString().startsWith("Giông tố\n");
		assertThat(jdbc.sql("""
				SELECT count(*) FROM knowledge_document WHERE status = 'WAITING' AND attempts = 0 AND embedding IS NULL
				  AND embedding_model IS NULL AND next_attempt_at <= now()""").query(Integer.class).single()).isOne();
	}

	@Test
	void touchesNothingWhenOnlyPriceStockConditionOrVisibilityChange() throws Exception {
		long id = add("Số đỏ");
		giveVectors();
		String before = rows();
		change(id, "price", 99_000, "quantity", 7, "condition", "WORN", "conditionNotes", "Bìa cũ")
				.andExpect(status().is2xxSuccessful());
		send("PUT", "/books/" + id + "/visibility", Map.of("visible", false)).andExpect(status().is2xxSuccessful());
		assertThat(jdbc.sql("SELECT visible FROM book").query(Boolean.class).single()).isFalse();
		assertThat(rows()).isEqualTo(before);
	}

	@Test
	void removesPartsThatAreNoLongerNeeded() throws Exception {
		long id = add("Số đỏ");
		change(id, "description", "Một câu về cuốn sách. ".repeat(200).strip())
				.andExpect(status().is2xxSuccessful());
		assertThat(contents(id)).hasSizeGreaterThan(2);
		change(id, "description", null).andExpect(status().is2xxSuccessful());
		assertThat(contents(id)).hasSize(1);
	}

	@Test
	void updatesAllBooksOfARenamedCategory() throws Exception {
		long first = add("Số đỏ");
		long second = add("Giông tố");
		long other = category("Khoa học");
		long third = book("Vũ trụ", other);
		updates.compare();
		giveVectors();

		send("PUT", "/categories/" + category, Map.of("name", "Tiểu thuyết")).andExpect(status().isNoContent());

		assertThat(contents(first)).singleElement().asString().contains("Danh mục: Tiểu thuyết");
		assertThat(contents(second)).singleElement().asString().contains("Danh mục: Tiểu thuyết");
		assertThat(jdbc.sql("SELECT book_id FROM knowledge_document WHERE status = 'READY'").query(Long.class).list())
				.containsExactly(third);
	}

	@Test
	void changesNothingWhenTheNewCategoryNameIsTaken() throws Exception {
		add("Số đỏ");
		category("Khoa học");
		String before = rows();
		send("PUT", "/categories/" + category, Map.of("name", "khoa học")).andExpect(status().isConflict());
		assertThat(rows()).isEqualTo(before);
	}

	@Test
	void losesTheDocumentsOfAllDeletedBooks() throws Exception {
		add("Số đỏ");
		add("Giông tố");
		transaction.executeWithoutResult(status -> {
			jdbc.sql("UPDATE book_photo SET book_id = NULL").update();
			jdbc.sql("DELETE FROM book").update();
		});
		assertThat(rows()).isEmpty();
	}

	@Test
	void writesOneDocumentForEachTopicOfThePolicies() throws Exception {
		savePolicies("A. Giao hàng\nTrong 3 ngày.\nB. Đổi trả\nTrong 7 ngày.");
		assertThat(policies()).containsExactly("A. Giao hàng\nTrong 3 ngày.", "B. Đổi trả\nTrong 7 ngày.");
		giveVectors();
		savePolicies("A. Giao hàng\nTrong 3 ngày.\nB. Đổi trả\nTrong 9 ngày.");
		assertThat(jdbc.sql("SELECT status FROM knowledge_document ORDER BY part").query(String.class).list())
				.containsExactly("READY", "WAITING");
		savePolicies("A. Giao hàng\nTrong 3 ngày.");
		assertThat(policies()).hasSize(1);
		// An older version of the website does not send the policies.
		savePolicies(null);
		assertThat(policies()).hasSize(1);
		savePolicies("");
		assertThat(policies()).isEmpty();
	}

	@Test
	void savesTheBookAndItsDocumentTogetherOrNotAtAll() {
		long id = book("Số đỏ", category);
		updates.compare();
		assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
			jdbc.sql("UPDATE book SET title = 'Giông tố'").update();
			documents.updateBooks(List.of(id));
			assertThat(contents(id)).singleElement().asString().startsWith("Giông tố");
			throw new IllegalStateException("Something else failed");
		})).hasMessage("Something else failed");
		assertThat(contents(id)).singleElement().asString().startsWith("Số đỏ");
	}

	// Changes at the same moment

	/** Without waiting for each other, the document would keep the old name of the category. */
	@Test
	void knowsBothChangesWhenABookIsSavedWhileItsCategoryIsRenamed() throws Exception {
		long id = book("Số đỏ", category);
		updates.compare();
		CountDownLatch renamed = new CountDownLatch(1);
		CountDownLatch finish = new CountDownLatch(1);
		var rename = CompletableFuture.runAsync(() -> transaction.executeWithoutResult(status -> {
			jdbc.sql("UPDATE category SET name = 'Tiểu thuyết' WHERE id = ?").param(category).update();
			documents.updateBooksOfCategory(category);
			renamed.countDown();
			await(finish);
		}));
		await(renamed);
		var added = CompletableFuture.supplyAsync(() -> transaction.execute(status -> {
			long second = book("Giông tố", category);
			documents.updateBooks(List.of(second));
			return second;
		}));
		Thread.sleep(300);
		assertThat(added).isNotDone();
		finish.countDown();
		rename.get(10, TimeUnit.SECONDS);

		assertThat(contents(added.get(10, TimeUnit.SECONDS))).singleElement().asString().contains("Tiểu thuyết");
		assertThat(contents(id)).singleElement().asString().contains("Tiểu thuyết");
	}

	@Test
	void makesNoDuplicatesWhenEverythingRunsAtOnce() throws Exception {
		List<Long> ids = IntStream.range(0, 30).mapToObj(i -> book("Sách " + i, category)).toList();
		var tasks = IntStream.range(0, 24).mapToObj(i -> CompletableFuture.runAsync(() -> {
			switch (i % 4) {
				case 0 -> updates.compare();
				case 1 -> transaction.executeWithoutResult(status -> {
					jdbc.sql("UPDATE category SET name = ? WHERE id = ?").params("Tên " + i, category).update();
					documents.updateBooksOfCategory(category);
				});
				case 2 -> transaction.executeWithoutResult(status -> {
					long id = ids.get(i);
					jdbc.sql("UPDATE book SET title = title || '!' WHERE id = ?").param(id).update();
					documents.updateBooks(List.of(id));
				});
				default -> transaction.executeWithoutResult(status -> {
					// Like the owner's deletion: locks in order first.
					List<Long> some = ids.subList(i, i + 3);
					jdbc.sql("SELECT id FROM book WHERE id IN (:ids) ORDER BY id FOR NO KEY UPDATE")
							.param("ids", some).query(Long.class).list();
					jdbc.sql("DELETE FROM book WHERE id IN (:ids)").param("ids", some).update();
				});
			}
		})).toList();
		for (var task : tasks) {
			task.get(30, TimeUnit.SECONDS);
		}
		assertThat(jdbc.sql("SELECT count(*) FROM knowledge_document").query(Long.class).single())
				.isEqualTo(jdbc.sql("SELECT count(*) FROM book").query(Long.class).single());
		String before = rows();
		updates.compare();
		assertThat(rows()).isEqualTo(before);
	}

	// Comparison

	/** More books than one group. */
	@Test
	void fillsAnExistingStoreAndThenChangesNothing() {
		jdbc.sql("""
				INSERT INTO book (title, author, category_id, condition, price, quantity, visible, search_text)
				SELECT 'Sách ' || n, 'Tác giả', ?, 'GOOD', 1000, 1, n % 2 = 0, 'sach' FROM generate_series(1, 1201) n
				""").param(category).update();
		jdbc.sql("UPDATE store_setting SET policies = ?").param("Đổi trả\nTrong 7 ngày.").update();

		updates.compare();

		assertThat(jdbc.sql("SELECT count(DISTINCT book_id) FROM knowledge_document").query(Integer.class).single())
				.isEqualTo(1201);
		assertThat(policies()).containsExactly("Đổi trả\nTrong 7 ngày.");
		giveVectors();
		String before = rows();
		updates.compare();
		assertThat(rows()).isEqualTo(before);
	}

	@Test
	void repairsMissingDifferentAndSuperfluousDocuments() {
		long missing = book("Số đỏ", category);
		long different = book("Giông tố", category);
		long superfluous = book("Vỡ đê", category);
		long right = book("Làm đĩ", category);
		jdbc.sql("UPDATE store_setting SET policies = ?").param("Đổi trả\nTrong 7 ngày.").update();
		updates.compare();
		giveVectors();
		List<String> correct = allContents();
		jdbc.sql("DELETE FROM knowledge_document WHERE book_id = ?").param(missing).update();
		jdbc.sql("UPDATE knowledge_document SET content = 'x', content_hash = 'x' WHERE book_id = ? OR kind = 'POLICY'")
				.param(different).update();
		jdbc.sql("""
				INSERT INTO knowledge_document (kind, book_id, part, content, words, content_hash)
				VALUES ('BOOK', ?, 1, 'x', '', 'x'), ('POLICY', NULL, 1, 'x', '', 'x')""").param(superfluous).update();

		updates.compare();

		assertThat(allContents()).isEqualTo(correct);
		// Only what was wrong needs a new vector.
		assertThat(jdbc.sql("SELECT book_id FROM knowledge_document WHERE status = 'READY'").query(Long.class).list())
				.containsExactlyInAnyOrder(superfluous, right);
	}

	@Test
	void triesFailedDocumentsAgain() {
		book("Số đỏ", category);
		updates.compare();
		jdbc.sql("""
				UPDATE knowledge_document SET status = 'FAILED', attempts = 8, next_attempt_at = now() + interval '1 day'
				""").update();
		updates.compare();
		assertThat(jdbc.sql("""
				SELECT status || attempts || (next_attempt_at <= now()) FROM knowledge_document
				""").query(String.class).single()).isEqualTo("WAITING0true");
	}

	private long category(String name) {
		return jdbc.sql("INSERT INTO category (name) VALUES (?) RETURNING id").param(name).query(Long.class).single();
	}

	/** Without an announcement, like a book from before the chatbot search. */
	private long book(String title, long category) {
		return jdbc.sql("""
				INSERT INTO book (title, author, category_id, condition, price, quantity, visible, search_text)
				VALUES (?, 'Vũ Trọng Phụng', ?, 'GOOD', 1000, 1, true, 'sach') RETURNING id""")
				.params(title, category).query(Long.class).single();
	}

	private long add(String title) throws Exception {
		send("POST", "/books", input(title)).andExpect(status().is2xxSuccessful());
		return jdbc.sql("SELECT max(id) FROM book").query(Long.class).single();
	}

	private ResultActions change(long id, Object... changes) throws Exception {
		Map<String, Object> input = input(jdbc.sql("SELECT title FROM book WHERE id = ?").param(id)
				.query(String.class).single());
		input.put("photoIds", jdbc.sql("SELECT id FROM book_photo WHERE book_id = ?").param(id)
				.query(String.class).list());
		input.put("loadedQuantity", 1);
		for (int i = 0; i < changes.length; i += 2) {
			input.put((String) changes[i], changes[i + 1]);
		}
		return send("PUT", "/books/" + id, input);
	}

	private Map<String, Object> input(String title) {
		UUID photo = UUID.randomUUID();
		jdbc.sql("INSERT INTO book_photo (id) VALUES (?)").param(photo).update();
		return new HashMap<>(Map.of("title", title, "author", "Vũ Trọng Phụng", "categoryId", category, "condition",
				"GOOD", "price", 45_000, "quantity", 1, "visible", true, "description", "Hay.", "photoIds",
				List.of(photo.toString())));
	}

	private void savePolicies(String policies) throws Exception {
		Map<String, Object> input = new HashMap<>(Map.of("name", "Tiệm", "phone", "0900000000", "deliveryFee", 0));
		input.put("policies", policies);
		send("PUT", "/settings", input).andExpect(status().is2xxSuccessful());
	}

	private ResultActions send(String method, String path, Object body) throws Exception {
		return mvc.perform(MockMvcRequestBuilders.request(HttpMethod.valueOf(method), "/api/admin" + path)
				.with(user("owner").roles("OWNER")).with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(body)));
	}

	private void giveVectors() {
		jdbc.sql("UPDATE knowledge_document SET status = 'READY', embedding = cast(? AS vector), embedding_model = 'test'")
				.param("[1" + ",0".repeat(1023) + "]").update();
	}

	private List<String> contents(long bookId) {
		return jdbc.sql("SELECT content FROM knowledge_document WHERE book_id = ? ORDER BY part").param(bookId)
				.query(String.class).list();
	}

	private List<String> policies() {
		return jdbc.sql("SELECT content FROM knowledge_document WHERE kind = 'POLICY' ORDER BY part")
				.query(String.class).list();
	}

	private List<String> allContents() {
		return jdbc.sql("SELECT content FROM knowledge_document ORDER BY book_id, part").query(String.class).list();
	}

	/** Every row with its version in the database, so writing the same values again would be noticed too. */
	private String rows() {
		return jdbc.sql("SELECT coalesce(string_agg(xmin || t::text, ';' ORDER BY id), '') FROM knowledge_document t")
				.query(String.class).single();
	}

	private static void await(CountDownLatch latch) {
		try {
			assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
		}
		catch (InterruptedException e) {
			throw new IllegalStateException(e);
		}
	}
}
