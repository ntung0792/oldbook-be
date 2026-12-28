package com.oldbook.signin;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Remembers which logins ended a short while ago, because their access tokens would otherwise work until they expire.
 * It is kept in memory, so checking a request needs no database query.
 */
@Component
class EndedLogins {

	private final Map<Long, Instant> ended = new ConcurrentHashMap<>();
	private final JdbcClient jdbc;

	EndedLogins(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	boolean contains(long login) {
		return ended.containsKey(login);
	}

	/** Counts from the moment the current transaction succeeds. */
	void add(List<Long> logins) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			remember(logins);
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				remember(logins);
			}
		});
	}

	private void remember(List<Long> logins) {
		logins.forEach(login -> ended.putIfAbsent(login, Instant.now()));
	}

	/** Also learns about logins that ended before a restart, or that a command ended, such as set-owner. */
	@Scheduled(fixedDelayString = "PT1M")
	void refresh() {
		// A little longer than an access token lives.
		ended.values().removeIf(Instant.now().minus(AccessTokens.LIFETIME.plusMinutes(2))::isAfter);
		remember(jdbc.sql("SELECT id FROM login WHERE ended_at > now() - make_interval(secs => :secs)")
				.param("secs", AccessTokens.LIFETIME.toSeconds())
				.query(Long.class)
				.list());
	}
}
