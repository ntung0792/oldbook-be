package com.oldbook.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** A wrong setting stops the server at the start, not when the first customer orders. */
class MailPropertiesTest {

	private static final String URL = "https://books.example.com";

	@ParameterizedTest
	@CsvSource(nullValues = "-", value = { "-, a@example.com, " + URL + ", MAIL_FROM", "tiem, a@example.com, " + URL
			+ ", MAIL_FROM", "tiem@example.com, chutiem, " + URL + ", MAIL_OWNER",
			"tiem@example.com, a@example.com, -, STORE_URL", "tiem@example.com, a@example.com, books.example.com, STORE_URL" })
	void refusesIncompleteSettings(String from, String owner, String storeUrl, String message) {
		assertThatThrownBy(() -> settings("mail.example.com", from, owner, storeUrl)).hasMessageContaining(message);
	}

	@Test
	void needsNothingWhenEmailsAreOff() {
		assertThat(settings("", "", "", "").enabled()).isFalse();
		assertThat(settings("", "", "a@example.com", "").ownerWantsEmails()).isFalse();
	}

	@Test
	void acceptsCompleteSettingsWithoutAnOwnerAddress() {
		MailProperties mail = settings("mail.example.com", "tiem@example.com", "", URL + "/");
		assertThat(mail.enabled()).isTrue();
		assertThat(mail.ownerWantsEmails()).isFalse();
		assertThat(mail.storeUrl()).isEqualTo(URL);
		assertThat(mail.toString()).doesNotContain("secret");
	}

	private static MailProperties settings(String host, String from, String owner, String storeUrl) {
		return new MailProperties(host, 587, "user", "secret", true, from, owner, storeUrl);
	}
}
