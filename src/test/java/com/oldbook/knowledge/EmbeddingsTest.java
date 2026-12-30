package com.oldbook.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;

import com.oldbook.ai.AiErrors;
import com.oldbook.store.ChatProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The settings, and what is different with Ollama. */
class EmbeddingsTest {

	private static final FakeEmbeddingService SERVICE = new FakeEmbeddingService();

	@BeforeEach
	void reset() {
		SERVICE.reset();
	}

	@Test
	void isOffWithoutAProvider() {
		assertThat(embeddings("", "", "key", "http://ollama").enabled()).isFalse();
		assertThat(new EmbeddingProperties(null, null, null, null).provider()).isEmpty();
	}

	/** The store must start, because the owner can remove the key to switch the assistant off. */
	@Test
	void isOffWithoutKeyOrAddress() {
		assertThat(embeddings("openai", "", "", "http://ollama").enabled()).isFalse();
		assertThat(embeddings("ollama", "", "key", "").enabled()).isFalse();
	}

	@Test
	void knowsTheUsualModels() {
		assertThat(embeddings("openai", "", "key", "").modelId()).isEqualTo("openai/text-embedding-3-large/1024");
		assertThat(embeddings("openai", "text-embedding-3-small", "key", "").modelId())
				.isEqualTo("openai/text-embedding-3-small/1024");
		assertThat(embeddings("ollama", "", "", "http://ollama").modelId()).isEqualTo("ollama/bge-m3/1024");
	}

	@Test
	void refusesUnknownSettings() {
		assertThatThrownBy(() -> embeddings("anthropic", "", "key", "")).hasMessageContaining("EMBEDDING_PROVIDER");
		assertThatThrownBy(() -> embeddings("ollama", "nomic-embed-text", "", "http://ollama"))
				.hasMessageContaining("EMBEDDING_MODEL can be only bge-m3").hasMessageContaining("1024 numbers");
	}

	@Test
	void asksOllamaOnce() {
		Embeddings ollama = embeddings("ollama", "", "", SERVICE.url());
		assertThat(ollama.of(List.of("Số đỏ", "Tắt đèn"))).hasSize(2);
		assertThat(SERVICE.bodies.getFirst().path("model").asString()).isEqualTo("bge-m3");

		SERVICE.reset();
		SERVICE.behavior = texts -> 500;
		assertThatThrownBy(() -> ollama.of(List.of("Số đỏ"))).satisfies(error -> {
			assertThat(AiErrors.reason(error)).isEqualTo("status 500");
			assertThat(AiErrors.status(error)).hasValue(500);
		});
		assertThat(SERVICE.requests).hasSize(1);
	}

	/** Ollama stops loading a model when the question that needs it does not wait any longer. */
	@Test
	void loadsAnOllamaModelInTheBackground() {
		Embeddings ollama = embeddings("ollama", "", "", SERVICE.url());
		ollama.loadIfNeeded();
		ollama.loadIfNeeded();
		assertThat(SERVICE.requests).hasSize(1);
		assertThat(SERVICE.bodies.getFirst().path("keep_alive").asString()).isEqualTo("-1m");

		SERVICE.behavior = texts -> {
			try {
				Thread.sleep(1_000);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			return 200;
		};
		assertThatThrownBy(() -> ollama.ofQuestion(List.of("Số đỏ"))).satisfies(error ->
				assertThat(AiErrors.isTooSlow(error)).isTrue());
		SERVICE.reset();
		ollama.loadIfNeeded();
		assertThat(SERVICE.requests).hasSize(1);
		assertThat(ollama.ofQuestion(List.of("Số đỏ"))).hasSize(1);
	}

	@Test
	void loadsNothingForOpenAi() {
		embeddings("openai", "", "key", "").loadIfNeeded();
		embeddings("", "", "", "").loadIfNeeded();
		assertThat(SERVICE.requests).isEmpty();
	}

	@Test
	void doesNotCallAStoppedOllamaTooSlow() throws Exception {
		int port;
		try (ServerSocket free = new ServerSocket(0)) {
			port = free.getLocalPort();
		}
		assertThatThrownBy(() -> embeddings("ollama", "", "", "http://localhost:" + port).of(List.of("Số đỏ")))
				.satisfies(error -> {
					assertThat(AiErrors.status(error)).isEmpty();
					assertThat(AiErrors.isTooSlow(error)).isFalse();
				});
	}

	private static Embeddings embeddings(String provider, String model, String key, String ollama) {
		ChatProperties.Service service = new ChatProperties.Service(key, "m", SERVICE.url() + "/v1",
				Duration.ofSeconds(2));
		return new Embeddings(new EmbeddingProperties(provider, model, Duration.ofMillis(500), Duration.ofSeconds(2)),
				new ChatProperties(List.of(), Duration.ofSeconds(2), 6_000, service, service,
						new ChatProperties.Ollama(ollama, "m", 8_192, Duration.ofSeconds(2))));
	}
}
