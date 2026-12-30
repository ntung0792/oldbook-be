package com.oldbook.knowledge;

import java.util.Comparator;
import java.util.List;

import com.oldbook.ai.OllamaConnection;
import com.oldbook.store.ChatProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.ollama.OllamaEmbeddingModel;
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.stereotype.Component;

/** Turns texts into vectors with the model from the settings. Key and address are the same as for the answers. */
@Component
class Embeddings {

	/** The service answered, but with something that cannot be used. */
	static final class UnusableVectorException extends RuntimeException {

		UnusableVectorException(String message) {
			super(message);
		}
	}

	private static final Logger log = LoggerFactory.getLogger(Embeddings.class);

	private final String modelId;
	/** Null when the search by meaning is off. */
	private final EmbeddingModel model;

	Embeddings(EmbeddingProperties properties, ChatProperties services) {
		modelId = properties.id();
		model = switch (properties.provider()) {
			case "openai" -> services.openai().key().isEmpty() ? off("OPENAI_API_KEY")
					: openAi(properties, services.openai());
			case "ollama" -> services.ollama().url().isEmpty() ? off("OLLAMA_URL")
					: ollama(properties, services.ollama());
			default -> null;
		};
	}

	boolean enabled() {
		return model != null;
	}

	String modelId() {
		return modelId;
	}

	/** One vector for each text, in the same order. Asks once. */
	List<float[]> of(List<String> texts) {
		List<float[]> vectors = model.call(new EmbeddingRequest(texts, null)).getResults().stream()
				.sorted(Comparator.comparing(Embedding::getIndex)).map(Embedding::getOutput).toList();
		if (vectors.size() != texts.size()) {
			throw new UnusableVectorException("wrong number of vectors");
		}
		vectors.forEach(Embeddings::check);
		return vectors;
	}

	private static void check(float[] vector) {
		if (vector.length != EmbeddingProperties.LENGTH) {
			throw new UnusableVectorException("vector with " + vector.length + " numbers");
		}
		double sum = 0;
		for (float number : vector) {
			sum += Math.abs(number);
		}
		// Only zeros, or something that is not a number.
		if (!(sum > 0) || Double.isInfinite(sum)) {
			throw new UnusableVectorException("vector without a direction");
		}
	}

	/** Not an error, because the owner can remove a key to switch the assistant off. */
	private static EmbeddingModel off(String missing) {
		log.warn("The search by meaning is off, because EMBEDDING_PROVIDER is set but {} is empty.", missing);
		return null;
	}

	private static EmbeddingModel openAi(EmbeddingProperties properties, ChatProperties.Service service) {
		return OpenAiEmbeddingModel.builder().options(OpenAiEmbeddingOptions.builder()
				.baseUrl(service.url())
				.apiKey(service.key())
				.model(properties.model())
				.timeout(properties.batchTimeout())
				// The next attempt is planned in the database.
				.maxRetries(0)
				.dimensions(EmbeddingProperties.LENGTH)
				.build()).build();
	}

	private static EmbeddingModel ollama(EmbeddingProperties properties, ChatProperties.Ollama service) {
		return OllamaEmbeddingModel.builder()
				.ollamaApi(OllamaConnection.to(service.url(), properties.batchTimeout()))
				.options(OllamaEmbeddingOptions.builder().model(properties.model()).build())
				.build();
	}
}
