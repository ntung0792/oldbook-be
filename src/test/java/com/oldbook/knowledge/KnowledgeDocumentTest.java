package com.oldbook.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.oldbook.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/** The rules that the database itself keeps. */
@IntegrationTest
@Transactional
class KnowledgeDocumentTest {

	@Autowired
	JdbcClient jdbc;

	private long category;

	@BeforeEach
	void prepare() {
		// Other tests can leave texts of the policies. Their deletion is rolled back too.
		jdbc.sql("DELETE FROM knowledge_document").update();
		category = jdbc.sql("INSERT INTO category (name) VALUES ('Tri thức') RETURNING id").query(Long.class).single();
	}

	@Test
	void findsTheNearestVector() {
		long near = book();
		long far = book();
		ready(near, vector(1, 0.1));
		ready(far, vector(0.1, 1));
		assertThat(jdbc.sql("SELECT book_id FROM knowledge_document ORDER BY embedding <=> cast(? AS vector)")
				.param(vector(1, 0)).query(Long.class).list()).containsExactly(near, far);
	}

	@Test
	void losesTheDocumentsOfDeletedBooks() {
		List<Long> books = List.of(book(), book(), book());
		books.forEach(id -> {
			document("BOOK", id, 0);
			document("BOOK", id, 1);
		});
		document("POLICY", null, 0);

		jdbc.sql("DELETE FROM book WHERE id IN (:ids)").param("ids", books.subList(0, 2)).update();

		assertThat(jdbc.sql("SELECT book_id FROM knowledge_document ORDER BY book_id, part").query(Long.class).list())
				.containsExactly(books.get(2), books.get(2), null);
	}

	@Test
	void keepsEachPartOfABookOnlyOnce() {
		long id = book();
		document("BOOK", id, 0);
		assertThatThrownBy(() -> document("BOOK", id, 0)).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void keepsEachPartOfThePoliciesOnlyOnce() {
		document("POLICY", null, 0);
		assertThatThrownBy(() -> document("POLICY", null, 0)).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void isNeverReadyWithoutAVector() {
		document("BOOK", book(), 0);
		assertThatThrownBy(() -> jdbc.sql("UPDATE knowledge_document SET status = 'READY'").update())
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	private long book() {
		return jdbc.sql("""
				INSERT INTO book (title, author, category_id, condition, price, quantity, visible, search_text)
				VALUES ('Sách', 'Tác giả', ?, 'GOOD', 1000, 1, true, 'sach tac gia') RETURNING id""")
				.param(category).query(Long.class).single();
	}

	private void document(String kind, Long bookId, int part) {
		jdbc.sql("""
				INSERT INTO knowledge_document (kind, book_id, part, content, words, content_hash)
				VALUES (?, ?, ?, 'Sách', to_tsvector('simple', 'sach'), 'hash')""")
				.params(kind, bookId, part).update();
	}

	private void ready(long bookId, String vector) {
		document("BOOK", bookId, 0);
		jdbc.sql("""
				UPDATE knowledge_document SET status = 'READY', embedding = cast(? AS vector), embedding_model = 'test'
				WHERE book_id = ?""").params(vector, bookId).update();
	}

	/** Zeros after the first two numbers. */
	private static String vector(double first, double second) {
		return "[" + first + "," + second + ",0".repeat(1022) + "]";
	}
}
