package com.oldbook.store;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The AI service that answers visitors' questions.
 *
 * @param key set with the OPENAI_API_KEY environment variable. Empty turns the assistant off.
 * @param model set with CHAT_MODEL
 * @param url where questions are sent. Tests use a server on the same computer.
 * @param timeout the longest time for one answer, including a second attempt
 */
@ConfigurationProperties("chat")
public record ChatProperties(String key, String model, String url, Duration timeout) {

	public ChatProperties {
		key = key == null ? "" : key.strip();
		if (!key.matches("[!-~]*")) {
			// Found here, because the later error would repeat the key.
			throw new IllegalArgumentException("OPENAI_API_KEY contains characters that no key has");
		}
	}

	public boolean enabled() {
		return !key.isEmpty();
	}

	/** Without the key. */
	@Override
	public String toString() {
		return "ChatProperties[" + model + "]";
	}
}
