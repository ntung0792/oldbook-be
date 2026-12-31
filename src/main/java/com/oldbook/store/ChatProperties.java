package com.oldbook.store;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The AI assistant that answers visitors' questions.
 *
 * @param providers the names of the services in the order in which they are asked, set with CHAT_PROVIDERS
 * @param timeout the longest time that a visitor waits for an answer, however many services are asked
 * @param contextTokens the space for everything that depends on the question, in estimated tokens
 */
@ConfigurationProperties("chat")
public record ChatProperties(List<String> providers, Duration timeout, int contextTokens, Service openai,
		Service anthropic, Ollama ollama) {

	/**
	 * An AI service that needs a key.
	 *
	 * @param key a secret. Empty turns this service off.
	 * @param url where questions are sent. Tests use a server on the same computer.
	 * @param timeout the longest time for the answer of this service
	 */
	public record Service(String key, String model, String url, Duration timeout) {

		public Service {
			key = key == null ? "" : key.strip();
		}

		/** Without the key. */
		@Override
		public String toString() {
			return "Service[" + model + "]";
		}
	}

	/**
	 * An AI model on our own computer.
	 *
	 * @param url where Ollama runs. Empty turns it off.
	 * @param context how many tokens the model can read and write for one question
	 * @param timeout the longest time for its answer
	 */
	public record Ollama(String url, String model, int context, Duration timeout) {

		public Ollama {
			url = url == null ? "" : url.strip();
		}
	}

	/** The question, the last answer, all mentioned books and the best results always need this much. */
	private static final int SMALLEST_CONTEXT = 5_900;

	public ChatProperties {
		if (contextTokens < SMALLEST_CONTEXT) {
			throw new IllegalArgumentException("CHAT_CONTEXT_TOKENS must be at least " + SMALLEST_CONTEXT);
		}
		checkKey("OPENAI_API_KEY", openai);
		checkKey("ANTHROPIC_API_KEY", anthropic);
		// A name that is there twice would be asked twice.
		providers = providers == null ? List.of() : providers.stream().distinct().toList();
		if (!List.of("openai", "anthropic", "ollama").containsAll(providers)) {
			throw new IllegalArgumentException("CHAT_PROVIDERS can contain only openai, anthropic and ollama");
		}
	}

	public boolean enabled() {
		return !active().isEmpty();
	}

	/** The names of the services that can be asked, in this order. */
	public List<String> active() {
		return providers.stream().filter(name -> switch (name) {
			case "openai" -> !openai.key().isEmpty();
			case "anthropic" -> !anthropic.key().isEmpty();
			default -> !ollama.url().isEmpty();
		}).toList();
	}

	private static void checkKey(String setting, Service service) {
		if (!service.key().matches("[!-~]*")) {
			// Found here, because the later error would repeat the key.
			throw new IllegalArgumentException(setting + " contains characters that no key has");
		}
	}
}
