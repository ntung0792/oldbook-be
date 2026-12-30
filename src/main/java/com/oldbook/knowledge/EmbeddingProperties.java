package com.oldbook.knowledge;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The model that turns texts into vectors, so the chatbot can search by meaning.
 *
 * @param provider "openai", "ollama", or empty to search by words only
 * @param model empty for the usual model of the provider
 * @param timeout the longest time for the vectors of one question, because a visitor waits for them
 * @param batchTimeout the longest time for the vectors of one group of texts
 */
@ConfigurationProperties("embedding")
record EmbeddingProperties(String provider, String model, Duration timeout, Duration batchTimeout) {

	/** What the database can store. */
	static final int LENGTH = 1_024;

	/** Models whose vectors have this length, or can be shortened to it by the service. The first is the usual one. */
	private static final Map<String, List<String>> MODELS = Map.of(
			"openai", List.of("text-embedding-3-large", "text-embedding-3-small"),
			"ollama", List.of("bge-m3"));

	EmbeddingProperties {
		provider = provider == null ? "" : provider.strip();
		model = model == null ? "" : model.strip();
		if (!provider.isEmpty()) {
			List<String> possible = MODELS.get(provider);
			if (possible == null) {
				throw new IllegalArgumentException("EMBEDDING_PROVIDER can be only openai, ollama or empty");
			}
			model = model.isEmpty() ? possible.getFirst() : model;
			if (!possible.contains(model)) {
				throw new IllegalArgumentException("EMBEDDING_MODEL can be only " + String.join(" or ", possible)
						+ " with " + provider + ". It is not known whether the vectors of another model have "
						+ LENGTH + " numbers, as the database needs.");
			}
		}
	}

	/** Saved with each vector, because vectors of different models cannot be compared. */
	String id() {
		return provider + "/" + model + "/" + LENGTH;
	}
}
