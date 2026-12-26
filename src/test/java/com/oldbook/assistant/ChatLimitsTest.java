package com.oldbook.assistant;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import com.oldbook.assistant.ChatLimits.Verdict;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChatLimitsTest {

	private Instant now = Instant.parse("2027-01-15T10:00:00Z");

	private final ChatLimits limits = new ChatLimits(new AssistantProperties(true, "k", "u", "e", "c", "low",
			BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, Duration.ofSeconds(1), 8, 0.7, 20, 5, 40),
			new Clock() {
				@Override
				public ZoneId getZone() {
					return ZoneOffset.UTC;
				}

				@Override
				public Clock withZone(ZoneId zone) {
					return this;
				}

				@Override
				public Instant instant() {
					return now;
				}
			});

	@Test
	void anAddressGetsFivePerMinuteAndFortyPerDay() {
		for (int i = 0; i < 40; i++) {
			assertThat(limits.tryQuestion("s" + i, "a")).isEqualTo(Verdict.OK);
			if (i % 5 == 4 && i < 39) {
				assertThat(limits.tryQuestion("s" + i, "a")).isEqualTo(Verdict.TOO_FAST);
				now = now.plusSeconds(61);
			}
		}
		now = now.plusSeconds(61);
		assertThat(limits.tryQuestion("new", "a")).isEqualTo(Verdict.DAY_USED_UP);
		assertThat(limits.tryQuestion("new", "b")).isEqualTo(Verdict.OK);
	}

	@Test
	void countsAreForgottenInTime() {
		limits.tryQuestion("s", "a");
		assertThat(limits.remembered()).isEqualTo(3);
		now = now.plusSeconds(60);
		limits.forget();
		assertThat(limits.remembered()).as("minute count gone").isEqualTo(2);
		now = now.plus(Duration.ofHours(24));
		limits.forget();
		assertThat(limits.remembered()).isZero();
	}
}
