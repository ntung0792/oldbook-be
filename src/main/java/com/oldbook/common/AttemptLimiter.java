package com.oldbook.common;

import java.util.function.Supplier;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Blocks a visitor for 15 minutes after 5 failures within 15 minutes. */
@Component
public class AttemptLimiter {

	public enum Kind {
		SIGN_IN
	}

	private final JdbcClient jdbc;
	private final TransactionTemplate transaction;

	AttemptLimiter(JdbcClient jdbc, TransactionTemplate transaction) {
		this.jdbc = jdbc;
		this.transaction = transaction;
	}

	/**
	 * Runs an action that fails with an ApiException. The failure is recorded before the action starts and
	 * removed when it succeeds, so sending many requests at the same moment does not get around the limit.
	 * Do not call this inside a transaction.
	 */
	public <T> T run(Kind kind, String visitorId, Supplier<T> action) {
		Long attempt = transaction.execute(status -> recordUnlessBlocked(kind, visitorId));
		try {
			T result = action.get();
			remove(attempt);
			return result;
		}
		catch (ApiException e) {
			throw e;
		}
		catch (RuntimeException e) {
			// Our own error is not the visitor's failure.
			remove(attempt);
			throw e;
		}
	}

	private Long recordUnlessBlocked(Kind kind, String visitorId) {
		jdbc.sql("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key, 0))")
				.param("key", kind + visitorId)
				.query(Integer.class)
				.single();
		boolean blocked = jdbc.sql("""
				SELECT count(*) = 5
				   AND max(created_at) - min(created_at) <= interval '15 minutes'
				   AND max(created_at) > now() - interval '15 minutes'
				FROM (SELECT created_at FROM attempt
				      WHERE kind = :kind AND visitor_id = :visitor
				      ORDER BY created_at DESC LIMIT 5) latest
				""")
				.param("kind", kind.name())
				.param("visitor", visitorId)
				.query(Boolean.class)
				.single();
		if (blocked) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS");
		}
		return jdbc.sql("INSERT INTO attempt (kind, visitor_id) VALUES (:kind, :visitor) RETURNING id")
				.param("kind", kind.name())
				.param("visitor", visitorId)
				.query(Long.class)
				.single();
	}

	private void remove(Long attempt) {
		jdbc.sql("DELETE FROM attempt WHERE id = :id").param("id", attempt).update();
	}

	@Scheduled(fixedDelayString = "PT15M")
	void deleteOldAttempts() {
		jdbc.sql("DELETE FROM attempt WHERE created_at < now() - interval '24 hours'").update();
	}
}
