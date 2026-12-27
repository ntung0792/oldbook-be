package com.oldbook.common;

import java.util.function.Supplier;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Limits how often a visitor can fail or place an order. */
@Component
public class AttemptLimiter {

	public enum Kind {
		SIGN_IN, LOOKUP, ORDER
	}

	private static final int MAX_ORDERS_PER_HOUR = 5;

	private final JdbcClient jdbc;
	private final TransactionTemplate transaction;

	AttemptLimiter(JdbcClient jdbc, TransactionTemplate transaction) {
		this.jdbc = jdbc;
		this.transaction = transaction;
	}

	/**
	 * Runs an action that fails with an ApiException, and blocks a visitor for 15 minutes after 5 failures
	 * within 15 minutes. The failure is recorded before the action starts and removed when it succeeds, so
	 * sending many requests at the same moment does not get around the limit. Do not call this inside a
	 * transaction.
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
		lock(kind + visitorId);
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
		return record(kind, visitorId);
	}

	/** Makes orders of one visitor, and orders for one phone number, wait until the current transaction ends. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void lockOrders(String visitorId, String phone) {
		// Always in this order, so two transactions never wait for each other.
		lock(Kind.ORDER + visitorId);
		lock("PHONE" + phone);
	}

	/** Counts an order that is being placed. It does not count when the transaction fails. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void countOrder(String visitorId) {
		int recent = jdbc.sql("""
				SELECT count(*) FROM attempt
				WHERE kind = :kind AND visitor_id = :visitor AND created_at > now() - interval '1 hour'
				""")
				.param("kind", Kind.ORDER.name())
				.param("visitor", visitorId)
				.query(Integer.class)
				.single();
		if (recent >= MAX_ORDERS_PER_HOUR) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ORDERS");
		}
		record(Kind.ORDER, visitorId);
	}

	private void lock(String key) {
		jdbc.sql("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key, 0))")
				.param("key", key)
				.query(Integer.class)
				.single();
	}

	private Long record(Kind kind, String visitorId) {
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
