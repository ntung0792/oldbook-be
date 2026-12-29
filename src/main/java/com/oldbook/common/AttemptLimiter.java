package com.oldbook.common;

import java.util.function.Supplier;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Limits how often a visitor can fail, register or place an order. */
@Component
public class AttemptLimiter {

	/** What is counted. Each kind has its own count, so failures of one kind never block another. */
	public enum Kind {
		OWNER_SIGN_IN(5, 15), LOOKUP(5, 15), ORDER(5, 60), REGISTRATION(5, 60), CUSTOMER_SIGN_IN(5, 15),
		/** Failed sign-ins for one account, from any visitor. An unknown name is counted in the same way. */
		CUSTOMER_PHONE(20, 60),
		/** Requests for an email to reset the password: by one visitor, and for one account. */
		PASSWORD_RESET(5, 60), PASSWORD_RESET_ACCOUNT(3, 60),
		/** Emails to verify an address: for one account, and to one address from any account. */
		EMAIL_VERIFICATION(5, 60), EMAIL_VERIFICATION_ADDRESS(5, 60),
		/** Links to verify an address that did not work, for one account. */
		EMAIL_LINK(10, 15),
		/** Questions to the AI assistant: by one visitor, and by all visitors, which limits the cost of a day. */
		CHAT(20, 60), CHAT_ALL(200, 24 * 60);

		private final int limit;
		private final int minutes;

		Kind(int limit, int minutes) {
			this.limit = limit;
			this.minutes = minutes;
		}
	}

	private final JdbcClient jdbc;
	private final TransactionTemplate transaction;

	AttemptLimiter(JdbcClient jdbc, TransactionTemplate transaction) {
		this.jdbc = jdbc;
		this.transaction = transaction;
	}

	/**
	 * Runs an action that fails with an ApiException, and blocks a visitor who fails too often. With a limit of 5 in
	 * 15 minutes, the fifth failure within 15 minutes blocks for 15 minutes. The failure is recorded before the action
	 * starts and removed when it succeeds, so sending many requests at the same moment does not get around the limit.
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
		lock(kind + visitorId);
		boolean blocked = jdbc.sql("""
				SELECT count(*) = :limit
				   AND max(created_at) - min(created_at) <= make_interval(mins => :minutes)
				   AND max(created_at) > now() - make_interval(mins => :minutes)
				FROM (SELECT created_at FROM attempt
				      WHERE kind = :kind AND visitor_id = :visitor
				      ORDER BY created_at DESC LIMIT :limit) latest
				""")
				.param("kind", kind.name())
				.param("visitor", visitorId)
				.param("limit", kind.limit)
				.param("minutes", kind.minutes)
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
		if (isUsedUp(Kind.ORDER, visitorId)) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ORDERS");
		}
		record(Kind.ORDER, visitorId);
	}

	/** Counts every attempt, whether it succeeds or not. Do not call this inside a transaction. */
	public void count(Kind kind, String visitorId) {
		transaction.executeWithoutResult(status -> {
			lock(kind + visitorId);
			if (isUsedUp(kind, visitorId)) {
				throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS");
			}
			record(kind, visitorId);
		});
	}

	private boolean isUsedUp(Kind kind, String visitorId) {
		int recent = jdbc.sql("""
				SELECT count(*) FROM attempt
				WHERE kind = :kind AND visitor_id = :visitor
				  AND created_at > now() - make_interval(mins => :minutes)
				""")
				.param("kind", kind.name())
				.param("visitor", visitorId)
				.param("minutes", kind.minutes)
				.query(Integer.class)
				.single();
		return recent >= kind.limit;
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

	/** Forgets all attempts, so a blocked visitor can try again. */
	public void clear(Kind kind, String visitorId) {
		jdbc.sql("DELETE FROM attempt WHERE kind = :kind AND visitor_id = :visitor")
				.param("kind", kind.name())
				.param("visitor", visitorId)
				.update();
	}

	private void remove(Long attempt) {
		jdbc.sql("DELETE FROM attempt WHERE id = :id").param("id", attempt).update();
	}

	@Scheduled(fixedDelayString = "PT15M")
	void deleteOldAttempts() {
		jdbc.sql("DELETE FROM attempt WHERE created_at < now() - interval '24 hours'").update();
	}
}
