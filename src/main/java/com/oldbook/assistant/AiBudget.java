package com.oldbook.assistant;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The monthly spending limit. The most a call can cost is added before the call, in one conditional
 * update. PostgreSQL runs updates of the same row one after another, so simultaneous requests, even
 * from several servers, cannot pass the limit together.
 */
@Component
class AiBudget {

	/** Money set aside for one call. */
	record Hold(LocalDate month, BigDecimal amount) {
	}

	private final JdbcTemplate jdbc;
	private final AssistantProperties settings;
	private final Clock clock;

	AiBudget(JdbcTemplate jdbc, AssistantProperties settings, Clock clock) {
		this.jdbc = jdbc;
		this.settings = settings;
		this.clock = clock;
	}

	/** Returns null when the limit does not allow the call. */
	Hold hold(BigDecimal mostItCanCost) {
		LocalDate month = today().withDayOfMonth(1);
		jdbc.update("insert into ai_budget (month, spent_usd) values (?, 0) on conflict do nothing", month);
		int updated = jdbc.update("""
				update ai_budget set spent_usd = spent_usd + ?
				where month = ? and spent_usd + ? <= ?""",
				mostItCanCost, month, mostItCanCost, settings.monthlyLimitUsd());
		return updated == 1 ? new Hold(month, mostItCanCost) : null;
	}

	/**
	 * Replaces the hold with the real cost. Called once, and only when the cost is known: after a crash,
	 * a timeout or an unclear answer the full hold stays counted.
	 */
	void settle(Hold hold, BigDecimal realCost) {
		jdbc.update("update ai_budget set spent_usd = spent_usd - ? + ? where month = ?",
				hold.amount(), realCost, hold.month());
	}

	void recordCall(long inputTokens, long outputTokens, BigDecimal cost) {
		jdbc.update("""
				insert into ai_usage as u (day, calls, input_tokens, output_tokens, cost_usd) values (?, 1, ?, ?, ?)
				on conflict (day) do update set calls = u.calls + 1, input_tokens = u.input_tokens + excluded.input_tokens,
				output_tokens = u.output_tokens + excluded.output_tokens, cost_usd = u.cost_usd + excluded.cost_usd""",
				today(), inputTokens, outputTokens, cost);
	}

	void recordQuestion() {
		jdbc.update("""
				insert into ai_usage as u (day, questions) values (?, 1)
				on conflict (day) do update set questions = u.questions + 1""", today());
	}

	private LocalDate today() {
		return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
	}
}
