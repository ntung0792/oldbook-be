package com.oldbook.knowledge;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The texts that need a vector. Everything is in the table, so nothing is lost when the server stops. Each step is one
 * short statement of its own: no lock is held while the service works, and two servers never wait for each other.
 */
@Repository
class EmbeddingQueue {

	static final int MOST_ATTEMPTS = 8;

	/** @param attempts including this one */
	record Waiting(long id, String content, String contentHash, int attempts) {
	}

	/** @param oldest how long the oldest waiting text has had no vector */
	record State(long waiting, long failed, Duration oldest) {
	}

	private final JdbcClient jdbc;

	EmbeddingQueue(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Counts an attempt. If the server stops before the result is saved, the texts are due again after 5 minutes. */
	List<Waiting> take(int limit) {
		return jdbc.sql("""
				UPDATE knowledge_document SET attempts = attempts + 1, next_attempt_at = now() + interval '5 minutes'
				WHERE id IN (
				    SELECT id FROM knowledge_document WHERE status = 'WAITING' AND next_attempt_at <= now()
				    ORDER BY next_attempt_at, id LIMIT :limit FOR UPDATE SKIP LOCKED)
				RETURNING id, content, content_hash, attempts
				""").param("limit", limit).query(Waiting.class).list();
	}

	/** Changes nothing when the text was changed in the meantime, or when somebody else was faster. */
	void save(Waiting document, float[] vector, String model) {
		jdbc.sql("""
				UPDATE knowledge_document SET status = 'READY', embedding = cast(:vector AS vector),
				    embedding_model = :model
				WHERE id = :id AND content_hash = :hash AND status = 'WAITING'
				""").param("vector", Arrays.toString(vector)).param("model", model).param("id", document.id())
				.param("hash", document.contentHash()).update();
	}

	/** The next attempt is after 1, 4, 9, ... and 49 minutes. Returns true when this was the last one. */
	boolean fail(Waiting document) {
		boolean last = document.attempts() >= MOST_ATTEMPTS;
		int changed = jdbc.sql("""
				UPDATE knowledge_document SET status = :status,
				    next_attempt_at = now() + attempts * attempts * interval '1 minute'
				WHERE id = :id AND content_hash = :hash AND status = 'WAITING' AND attempts = :attempts
				""").param("status", last ? "FAILED" : "WAITING").param("id", document.id())
				.param("hash", document.contentHash()).param("attempts", document.attempts()).update();
		return last && changed > 0;
	}

	/**
	 * Gives texts whose vector could not be made another round of attempts. Returns their number. Does not wait for
	 * locked texts, because the owner could be deleting their books, and then each could wait for the other.
	 */
	int retryFailed() {
		return jdbc.sql("""
				UPDATE knowledge_document SET status = 'WAITING', attempts = 0, next_attempt_at = now()
				WHERE id IN (SELECT id FROM knowledge_document WHERE status = 'FAILED' FOR UPDATE SKIP LOCKED)
				""").update();
	}

	/**
	 * Vectors of different models cannot be compared. Returns the number of removed vectors. Like above, it does not
	 * wait for locked texts, so some can be left.
	 */
	int removeOtherModels(String model) {
		return jdbc.sql("""
				UPDATE knowledge_document SET status = 'WAITING', attempts = 0, next_attempt_at = now(),
				    waiting_since = now(), embedding = NULL, embedding_model = NULL
				WHERE id IN (
				    SELECT id FROM knowledge_document WHERE embedding_model <> :model FOR UPDATE SKIP LOCKED)
				""").param("model", model).update();
	}

	boolean hasOtherModels(String model) {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM knowledge_document WHERE embedding_model <> :model)")
				.param("model", model).query(Boolean.class).single();
	}

	State state() {
		return jdbc.sql("""
				SELECT count(*) FILTER (WHERE status = 'WAITING') AS waiting,
				    count(*) FILTER (WHERE status = 'FAILED') AS failed,
				    coalesce(extract(epoch FROM now() - min(waiting_since) FILTER (WHERE status = 'WAITING')), 0) AS age
				FROM knowledge_document
				""").query((row, number) -> new State(row.getLong("waiting"), row.getLong("failed"),
						Duration.ofSeconds(row.getLong("age")))).single();
	}
}
