package com.oldbook.store;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The AI assistant that answers visitors' questions.
 *
 * @param timeout the longest time that a visitor waits for an answer
 */
@ConfigurationProperties("chat")
public record ChatProperties(OpenAi openai, Duration timeout) {

	/**
	 * @param key set with the OPENAI_API_KEY environment variable. Empty turns this service off.
	 * @param model set with OPENAI_MODEL
	 * @param url where questions are sent. Tests use a server on the same computer.
	 */
	public record OpenAi(String key, String model, String url) {

		public OpenAi {
			key = checkedKey("OPENAI_API_KEY", key);
		}

		public boolean enabled() {
			return !key.isEmpty();
		}

		/** Without the key. */
		@Override
		public String toString() {
			return "OpenAi[" + model + "]";
		}
	}

	public boolean enabled() {
		return openai.enabled();
	}

	private static String checkedKey(String setting, String key) {
		String checked = key == null ? "" : key.strip();
		if (!checked.matches("[!-~]*")) {
			// Found here, because the later error would repeat the key.
			throw new IllegalArgumentException(setting + " contains characters that no key has");
		}
		return checked;
	}
}
