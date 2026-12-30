package com.oldbook.store;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The AI assistant that answers visitors' questions.
 *
 * @param providers the names of the services in the order in which they are asked, set with CHAT_PROVIDERS
 * @param timeout the longest time that a visitor waits for an answer, however many services are asked
 */
@ConfigurationProperties("chat")
public record ChatProperties(List<String> providers, Duration timeout, Service openai, Service anthropic) {

	/**
	 * One AI service.
	 *
	 * @param key a secret. Empty turns this service off.
	 * @param url where questions are sent. Tests use a server on the same computer.
	 * @param timeout the longest time for the answer of this service
	 */
	public record Service(String key, String model, String url, Duration timeout) {

		public Service {
			key = key == null ? "" : key.strip();
		}

		public boolean enabled() {
			return !key.isEmpty();
		}

		/** Without the key. */
		@Override
		public String toString() {
			return "Service[" + model + "]";
		}
	}

	public ChatProperties {
		checkKey("OPENAI_API_KEY", openai);
		checkKey("ANTHROPIC_API_KEY", anthropic);
		// A name that is there twice would be asked twice.
		providers = providers == null ? List.of() : providers.stream().distinct().toList();
		if (!List.of("openai", "anthropic").containsAll(providers)) {
			throw new IllegalArgumentException("CHAT_PROVIDERS can contain only openai and anthropic");
		}
	}

	public boolean enabled() {
		return providers.stream().anyMatch(name -> service(name).enabled());
	}

	public Service service(String name) {
		return name.equals("openai") ? openai : anthropic;
	}

	private static void checkKey(String setting, Service service) {
		if (!service.key().matches("[!-~]*")) {
			// Found here, because the later error would repeat the key.
			throw new IllegalArgumentException(setting + " contains characters that no key has");
		}
	}
}
