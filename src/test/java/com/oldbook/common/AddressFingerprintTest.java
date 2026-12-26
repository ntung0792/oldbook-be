package com.oldbook.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AddressFingerprintTest {

	private final AddressFingerprint fingerprint = new AddressFingerprint();

	@Test
	void hidesTheAddressAndChangesWithTheDailyKey() {
		String first = fingerprint.of("203.0.113.7");
		assertThat(first).hasSize(32).doesNotContain("203").isEqualTo(fingerprint.of("203.0.113.7"))
				.isNotEqualTo(fingerprint.of("203.0.113.8"));
		assertThat(fingerprint.of("2001:db8:1:2::1")).as("one IPv6 household").isEqualTo(fingerprint.of("2001:db8:1:2:ffff::9"))
				.isNotEqualTo(fingerprint.of("2001:db8:1:3::1"));
		fingerprint.replaceKey();
		assertThat(fingerprint.of("203.0.113.7")).isNotEqualTo(first);
	}
}
