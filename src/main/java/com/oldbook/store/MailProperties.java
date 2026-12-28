package com.oldbook.store;

import com.oldbook.common.EmailAddress;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How the store sends emails about orders. Set with environment variables such as MAIL_HOST.
 *
 * @param host the mail service. Empty turns emails off, and then nothing else is needed.
 * @param username empty for a mail service without sign-in
 * @param encrypted false only for tests with a mailbox on the same computer
 * @param from the address the emails come from
 * @param owner gets an email about every new order. Empty means no such email.
 * @param storeUrl the public address of the store, for links
 */
@ConfigurationProperties("mail")
public record MailProperties(String host, int port, String username, String password, boolean encrypted, String from,
		String owner, String storeUrl) {

	public MailProperties {
		if (isSet(host)) {
			require(isSet(from) && from.matches(EmailAddress.PATTERN), "MAIL_FROM must be an email address");
			require(!isSet(owner) || owner.matches(EmailAddress.PATTERN), "MAIL_OWNER must be an email address or empty");
			require(isSet(storeUrl) && storeUrl.matches("https?://[^\\s/]+/?"),
					"STORE_URL must be the address of the store, such as https://books.example.com");
			storeUrl = storeUrl.replaceFirst("/$", "");
		}
	}

	public boolean enabled() {
		return isSet(host);
	}

	public boolean ownerWantsEmails() {
		return enabled() && isSet(owner);
	}

	public boolean needsSignIn() {
		return isSet(username);
	}

	private static boolean isSet(String value) {
		return value != null && !value.isBlank();
	}

	private static void require(boolean correct, String message) {
		if (!correct) {
			throw new IllegalArgumentException(message);
		}
	}

	/** Without the password. */
	@Override
	public String toString() {
		return "MailProperties[" + host + ":" + port + "]";
	}
}
