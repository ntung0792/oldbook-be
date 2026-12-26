package com.oldbook.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * Slows repeated sign-in attempts per address. The account itself is never locked, so a stranger
 * cannot keep the owner out.
 */
@Component
class LoginThrottle {

	private static final int FREE_ATTEMPTS = 3;
	private static final Duration LONGEST_WAIT = Duration.ofMinutes(5);
	private static final Duration FORGET_AFTER = Duration.ofHours(1);

	private record Attempts(int count, Instant last, Instant blockedUntil) {
	}

	private final Map<String, Attempts> attempts = new HashMap<>();
	private final Clock clock;

	LoginThrottle(Clock clock) {
		this.clock = clock;
	}

	/** Counts the attempt before the password is checked. Returns the wait in seconds, or 0 to go ahead. */
	synchronized long tryAttempt(String address) {
		Instant now = clock.instant();
		attempts.values().removeIf(a -> a.last().plus(FORGET_AFTER).isBefore(now));
		Attempts previous = attempts.getOrDefault(address, new Attempts(0, now, now));
		if (previous.blockedUntil().isAfter(now)) {
			return Duration.between(now, previous.blockedUntil()).toSeconds() + 1;
		}
		int count = previous.count() + 1;
		Duration wait = Duration.ZERO;
		if (count >= FREE_ATTEMPTS) {
			wait = Duration.ofSeconds(1L << Math.min(count - FREE_ATTEMPTS + 1, 9));
			wait = wait.compareTo(LONGEST_WAIT) > 0 ? LONGEST_WAIT : wait;
		}
		attempts.put(address, new Attempts(count, now, now.plus(wait)));
		return 0;
	}

	synchronized void succeeded(String address) {
		attempts.remove(address);
	}
}
