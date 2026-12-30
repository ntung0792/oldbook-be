package com.oldbook.knowledge;

import java.sql.Types;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps the texts that the chatbot searches equal to the books and policies. A changed text loses its vector and waits
 * for a new one. An unchanged text is not touched.
 */
@Service
class KnowledgeDocuments {

	/** So the memory does not grow with the number of books. */
	private static final int GROUP = 500;

	/** Any number that nothing else uses for a lock of this kind. */
	private static final int LOCK = 143;

	private static final String BOOK_TEXTS = """
			SELECT b.id, b.title, b.author, c.name AS category, b.publisher, b.published_year, b.description
			FROM book b JOIN category c ON c.id = b.category_id
			""";

	private record Saved(Long bookId, int part, String hash) {
	}

	private final JdbcClient jdbc;
	private final NamedParameterJdbcOperations batch;

	KnowledgeDocuments(JdbcClient jdbc, NamedParameterJdbcOperations batch) {
		this.jdbc = jdbc;
		this.batch = batch;
	}

	@Transactional
	void updateBooks(Collection<Long> ids) {
		// Books are always locked first and in this order, like in an order or a deletion, so nobody waits in a circle.
		lockAndUpdate(jdbc.sql("SELECT id FROM book WHERE id = ANY(:ids) ORDER BY id FOR NO KEY UPDATE")
				.param("ids", ids.toArray(Long[]::new)).query(Long.class).list());
	}

	@Transactional
	void updateBooksOfCategory(long categoryId) {
		lockAndUpdate(jdbc.sql("SELECT id FROM book WHERE category_id = :id ORDER BY id FOR NO KEY UPDATE")
				.param("id", categoryId).query(Long.class).list());
	}

	private void lockAndUpdate(List<Long> ids) {
		waitForOtherChanges();
		for (int start = 0; start < ids.size(); start += GROUP) {
			List<Long> group = ids.subList(start, Math.min(start + GROUP, ids.size()));
			List<BookText> books = jdbc.sql(BOOK_TEXTS + "WHERE b.id = ANY(:ids)")
					.param("ids", group.toArray(Long[]::new)).query(BookText.class).list();
			Map<Long, List<Saved>> saved = savedOf(books);
			for (BookText book : books) {
				replace(book.id(), saved.getOrDefault(book.id(), List.of()), book.passages());
			}
		}
	}

	@Transactional
	void updatePolicies() {
		waitForOtherChanges();
		String policies = jdbc.sql("SELECT policies FROM store_setting").query(String.class).optional().orElse(null);
		List<Saved> saved = jdbc.sql("""
				SELECT book_id, part, content_hash AS hash FROM knowledge_document WHERE kind = 'POLICY'
				""").query(Saved.class).list();
		replace(null, saved, PolicyText.passages(policies));
	}

	/**
	 * Finds the books whose documents are missing or different. Changes and locks nothing, so a comparison of a correct
	 * store costs only reading.
	 *
	 * @param after the last book of the previous group, 0 at the beginning
	 */
	Comparison compareBooks(long after) {
		List<BookText> books = jdbc.sql(BOOK_TEXTS + "WHERE b.id > :after ORDER BY b.id LIMIT :limit")
				.param("after", after).param("limit", GROUP).query(BookText.class).list();
		Map<Long, List<Saved>> saved = savedOf(books);
		List<Long> different = books.stream()
				.filter(book -> !isSame(saved.getOrDefault(book.id(), List.of()), book.passages()))
				.map(BookText::id).toList();
		return new Comparison(different, books.isEmpty() ? null : books.getLast().id());
	}

	/** @param last null when there were no more books */
	record Comparison(List<Long> different, Long last) {
	}

	/** Gives documents whose vector could not be made another round of attempts. Returns their number. */
	int retryFailed() {
		return jdbc.sql("""
				UPDATE knowledge_document SET status = 'WAITING', attempts = 0, next_attempt_at = now()
				WHERE status = 'FAILED'
				""").update();
	}

	/**
	 * Until the end of the transaction. Otherwise a book that is saved while its category is renamed could keep the old
	 * name. What is read after this includes everything that others have saved before.
	 */
	private void waitForOtherChanges() {
		jdbc.sql("SELECT pg_advisory_xact_lock(:lock)").param("lock", LOCK).query(rows -> {
		});
	}

	private Map<Long, List<Saved>> savedOf(List<BookText> books) {
		return jdbc.sql("""
				SELECT book_id, part, content_hash AS hash FROM knowledge_document WHERE book_id = ANY(:ids)
				""").param("ids", books.stream().map(BookText::id).toArray(Long[]::new)).query(Saved.class).list()
				.stream().collect(Collectors.groupingBy(Saved::bookId));
	}

	private static boolean isSame(List<Saved> saved, List<Passage> passages) {
		return saved.size() == passages.size()
				&& saved.stream().allMatch(old -> old.part() < passages.size()
						&& old.hash().equals(passages.get(old.part()).hash()));
	}

	/** @param bookId null for the policies */
	private void replace(Long bookId, List<Saved> saved, List<Passage> passages) {
		if (isSame(saved, passages)) {
			return;
		}
		Map<Integer, String> hashes = saved.stream().collect(Collectors.toMap(Saved::part, Saved::hash));
		SqlParameterSource[] changed = IntStream.range(0, passages.size())
				.filter(part -> !Objects.equals(hashes.get(part), passages.get(part).hash()))
				.mapToObj(part -> row(bookId, part, passages.get(part)))
				.toArray(SqlParameterSource[]::new);
		batch.batchUpdate("""
				INSERT INTO knowledge_document (kind, book_id, part, content, words, content_hash)
				VALUES (:kind, :book, :part, :content, setweight(to_tsvector('simple', :main), 'A')
				    || setweight(to_tsvector('simple', :other), 'D'), :hash)
				ON CONFLICT (book_id, kind, part) DO UPDATE SET content = excluded.content, words = excluded.words,
				    content_hash = excluded.content_hash, status = 'WAITING', attempts = 0, next_attempt_at = now(),
				    waiting_since = now(), embedding = NULL, embedding_model = NULL
				""", changed);
		jdbc.sql("""
				DELETE FROM knowledge_document
				WHERE kind = :kind AND book_id IS NOT DISTINCT FROM cast(:book AS bigint) AND part >= :parts
				""").param("kind", kind(bookId)).param("book", bookId, Types.BIGINT)
				.param("parts", passages.size()).update();
	}

	private static SqlParameterSource row(Long bookId, int part, Passage passage) {
		return new MapSqlParameterSource("kind", kind(bookId))
				.addValue("book", bookId, Types.BIGINT)
				.addValue("part", part)
				.addValue("content", passage.content())
				.addValue("main", Passage.words(passage.mainText()))
				.addValue("other", Passage.words(passage.otherText()))
				.addValue("hash", passage.hash());
	}

	private static String kind(Long bookId) {
		return bookId == null ? "POLICY" : "BOOK";
	}
}
