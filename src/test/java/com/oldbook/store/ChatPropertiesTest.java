package com.oldbook.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;

import com.oldbook.store.ChatProperties.Ollama;
import com.oldbook.store.ChatProperties.Service;
import org.junit.jupiter.api.Test;

class ChatPropertiesTest {

	@Test
	void isOnWhenOneOfTheNamedServicesHasAKey() {
		assertThat(chat(List.of("openai", "anthropic"), "", "").enabled()).isFalse();
		assertThat(chat(List.of("openai", "anthropic"), "", "key").enabled()).isTrue();
		assertThat(chat(List.of("openai"), "", "key").enabled()).isFalse();
		assertThat(chat(List.of(), "key", "key").enabled()).isFalse();
	}

	@Test
	void usesOllamaOnlyWithAnAddress() {
		List<String> all = List.of("openai", "anthropic", "ollama");
		assertThat(chat(all, "", "", "").enabled()).isFalse();
		assertThat(chat(all, "key", "", "http://ollama:11434").active()).containsExactly("openai", "ollama");
		assertThat(chat(List.of("openai"), "", "", "http://ollama:11434").enabled()).isFalse();
	}

	@Test
	void namesEachServiceOnlyOnce() {
		assertThat(chat(List.of("openai", "anthropic", "openai"), "key", "key").providers())
				.containsExactly("openai", "anthropic");
	}

	@Test
	void refusesAnUnknownService() {
		assertThatThrownBy(() -> chat(List.of("openai", "opnai"), "key", "key"))
				.hasMessageContaining("CHAT_PROVIDERS can contain only");
	}

	@Test
	void neverShowsAKey() {
		assertThat(chat(List.of("openai"), "secret-one", "secret-two").toString()).doesNotContain("secret");
		assertThatThrownBy(() -> chat(List.of("openai"), "key", "secrét")).hasMessageContaining("ANTHROPIC_API_KEY")
				.hasMessageNotContaining("secr");
	}

	@Test
	void refusesASpaceThatIsTooSmallForTheMostImportantParts() {
		assertThatThrownBy(() -> new ChatProperties(List.of(), Duration.ofSeconds(1), 5_899, null, null, null))
				.hasMessageContaining("CHAT_CONTEXT_TOKENS must be at least 5900");
	}

	private static ChatProperties chat(List<String> providers, String openAiKey, String anthropicKey) {
		return chat(providers, openAiKey, anthropicKey, "");
	}

	private static ChatProperties chat(List<String> providers, String openAiKey, String anthropicKey, String ollamaUrl) {
		Duration second = Duration.ofSeconds(1);
		return new ChatProperties(providers, second, 6_000, new Service(openAiKey, "model", "url", second),
				new Service(anthropicKey, "model", "url", second), new Ollama(ollamaUrl, "model", 8192, second));
	}
}
