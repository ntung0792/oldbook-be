package com.oldbook.store;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param host the mail service, set with the MAIL_HOST environment variable. Empty turns emails off. */
@ConfigurationProperties("mail")
public record MailProperties(String host) {

	public boolean enabled() {
		return host != null && !host.isBlank();
	}
}
