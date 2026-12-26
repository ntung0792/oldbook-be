package com.oldbook.assistant;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Counts questions per chat session and per address. Everything is in memory only. Addresses arrive
 * here already as fingerprints. Minute counts are dropped within 2 minutes, the others within 24 hours.
 */
@Component
class ChatLimits {

	enum Verdict {
		OK, SESSION_USED_UP, TOO_FAST, DAY_USED_UP
	}

	private static final Duration MINUTE = Duration.ofMinutes(1);
	static final Duration DAY = Duration.ofHours(24);

	private record Count(int used, Instant since) {
	}

	private final Map<String, Count> sessions = new HashMap<>();
	private final Map<String, Count> minutes = new HashMap<>();
	private final Map<String, Count> days = new HashMap<>();
	private final SecureRandom random = new SecureRandom();
	private final AssistantProperties settings;
	private final Clock clock;

	ChatLimits(AssistantProperties settings, Clock clock) {
		this.settings = settings;
		this.clock = clock;
	}

	/** Keeps a session this server knows; anything else, also an invented value, gets a new one. */
	synchronized String session(String claimed) {
		if (claimed != null && sessions.containsKey(claimed)) {
			return claimed;
		}
		byte[] bytes = new byte[16];
		random.nextBytes(bytes);
		return HexFormat.of().formatHex(bytes);
	}

	/** Counts the question if all three limits allow it. */
	synchronized Verdict tryQuestion(String session, String address) {
		Count day = current(days, address, DAY);
		Count minute = current(minutes, address, MINUTE);
		Count mine = current(sessions, session, DAY);
		if (day.used() >= settings.questionsPerDay()) {
			return Verdict.DAY_USED_UP;
		}
		if (minute.used() >= settings.questionsPerMinute()) {
			return Verdict.TOO_FAST;
		}
		if (mine.used() >= settings.questionsPerSession()) {
			return Verdict.SESSION_USED_UP;
		}
		days.put(address, new Count(day.used() + 1, day.since()));
		minutes.put(address, new Count(minute.used() + 1, minute.since()));
		sessions.put(session, new Count(mine.used() + 1, mine.since()));
		return Verdict.OK;
	}

	@Scheduled(fixedRate = 60_000)
	synchronized void forget() {
		Instant now = clock.instant();
		minutes.values().removeIf(count -> !count.since().plus(MINUTE).isAfter(now));
		days.values().removeIf(count -> !count.since().plus(DAY).isAfter(now));
		sessions.values().removeIf(count -> !count.since().plus(DAY).isAfter(now));
	}

	synchronized int remembered() {
		return sessions.size() + minutes.size() + days.size();
	}

	private Count current(Map<String, Count> counts, String key, Duration window) {
		Instant now = clock.instant();
		Count count = counts.get(key);
		return count == null || !count.since().plus(window).isAfter(now) ? new Count(0, now) : count;
	}
}
