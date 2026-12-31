package com.oldbook.knowledge;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;

import com.oldbook.ai.AiErrors;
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
	/** Both are null when the search by meaning is off. */
	private final EmbeddingModel model;
	private final EmbeddingModel modelForQuestions;
	private final boolean mustBeLoaded;
	private volatile boolean loaded;

	Embeddings(EmbeddingProperties properties, ChatProperties services) {
		modelId = properties.id();
		String missing = switch (properties.provider()) {
			case "openai" -> services.openai().key().isEmpty() ? "OPENAI_API_KEY" : null;
			case "ollama" -> services.ollama().url().isEmpty() ? "OLLAMA_URL" : null;
			default -> "";
		};
		boolean on = missing == null;
		if (!on && !missing.isEmpty()) {
			// Not an error, because the owner can remove a key to switch the assistant off.
			log.warn("The search by meaning is off, because EMBEDDING_PROVIDER is set but {} is empty.", missing);
		}
		model = on ? model(properties, services, properties.batchTimeout()) : null;
		modelForQuestions = on ? model(properties, services, properties.timeout()) : null;
		mustBeLoaded = on && properties.provider().equals("ollama");
	}

	private static EmbeddingModel model(EmbeddingProperties properties, ChatProperties services, Duration timeout) {
		return properties.provider().equals("openai") ? openAi(properties, services.openai(), timeout)
				: ollama(properties, services.ollama(), timeout);
	}

	boolean enabled() {
		return model != null;
	}

	String modelId() {
		return modelId;
	}

	boolean isOllama() {
		return mustBeLoaded;
	}

	/** One vector for each text, in the same order. Asks once. */
	List<float[]> of(List<String> texts) {
		return ask(model, texts);
	}

	/** The same with a short time limit, because a visitor waits. */
	List<float[]> ofQuestion(List<String> texts) {
		try {
			return ask(modelForQuestions, texts);
		}
		catch (RuntimeException e) {
			if (AiErrors.isTooSlow(e)) {
				loaded = false;
			}
			throw e;
		}
	}

	/**
	 * Ollama loads a model with the first request, and stops loading when nobody waits any longer. That takes longer than
	 * a question may wait, so without this no question would ever get a vector.
	 */
	void loadIfNeeded() {
		if (mustBeLoaded && !loaded) {
			tryModel();
		}
	}

	/** Fails when the model cannot make a vector now. */
	void tryModel() {
		ask(model, List.of("sách"));
		loaded = true;
	}

	/** Never a part of the text or key. */
	static String reason(RuntimeException error) {
		return error instanceof UnusableVectorException ? error.getMessage() : AiErrors.reason(error);
	}

	private static List<float[]> ask(EmbeddingModel model, List<String> texts) {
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

	private static EmbeddingModel openAi(EmbeddingProperties properties, ChatProperties.Service service,
			Duration timeout) {
		return OpenAiEmbeddingModel.builder().options(OpenAiEmbeddingOptions.builder()
				.baseUrl(service.url())
				.apiKey(service.key())
				.model(properties.model())
				.timeout(timeout)
				// The next attempt for a book is planned in the database. A question goes on without a vector.
				.maxRetries(0)
				.dimensions(EmbeddingProperties.LENGTH)
				.build()).build();
	}

	private static EmbeddingModel ollama(EmbeddingProperties properties, ChatProperties.Ollama service,
			Duration timeout) {
		return OllamaEmbeddingModel.builder()
				.ollamaApi(OllamaConnection.to(service.url(), timeout))
				// Stays loaded. A question cannot wait until it is loaded again.
				.options(OllamaEmbeddingOptions.builder().model(properties.model()).keepAlive("-1m").build())
				.build();
	}
}
