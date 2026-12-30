package com.oldbook.chat;

import java.io.InterruptedIOException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.OutputConfig;
import com.oldbook.store.ChatProperties;
import com.oldbook.store.ChatProperties.Ollama;
import com.oldbook.store.ChatProperties.Service;
import com.openai.errors.OpenAIServiceException;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.openai.responses.OpenAiResponsesChatModel;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Prepares Spring AI for each AI service. Everything that is different between the services is only here. */
@Component
class AiProviders {

	/**
	 * @param timeout the longest time for the answer of this service
	 * @param longestText how many characters it can read for one question
	 */
	record Provider(String name, ChatClient client, Duration timeout, int longestText) {
	}

	/** Includes what the model thinks before it answers. */
	private static final int MAX_OUTPUT_TOKENS = 3000;

	/** Ollama is told not to think, so this is only for the answer. */
	private static final int OLLAMA_OUTPUT_TOKENS = 1000;

	/** Ollama is near. When it does not run, nobody should wait for it. */
	private static final Duration OLLAMA_CONNECT_TIMEOUT = Duration.ofSeconds(2);

	/** On the safe side: in our complete texts, a token had 2.5 to 3 characters. */
	private static final double CHARACTERS_PER_TOKEN = 2.2;

	/** The form in which the AI must answer, see {@link AiService.Reply}. */
	private static final String REPLY_SCHEMA = """
			{"type":"object",
			"properties":{"answer":{"type":"string"},"bookIds":{"type":"array","items":{"type":"integer"}}},
			"required":["answer","bookIds"],"additionalProperties":false}""";

	/** With these codes, OpenAI refuses a question before its model has read it. */
	private static final Set<String> REFUSALS = Set.of("invalid_prompt", "content_policy_violation");

	private final List<Provider> active;

	AiProviders(ChatProperties properties) {
		active = properties.active().stream().map(name -> switch (name) {
			case "openai" -> cloud(name, properties.openai(), openAi(properties.openai()));
			case "anthropic" -> cloud(name, properties.anthropic(), anthropic(properties.anthropic()));
			default -> new Provider(name, ChatClient.create(ollama(properties.ollama())), properties.ollama().timeout(),
					longestText(properties.ollama().context()));
		}).toList();
	}

	/** The services that are switched on, in the order in which they are asked. */
	List<Provider> active() {
		return active;
	}

	/** These models read far more than we ever send. */
	private static Provider cloud(String name, Service service, ChatModel model) {
		return new Provider(name, ChatClient.create(model), service.timeout(), Integer.MAX_VALUE);
	}

	/** What is left beside the answer. Ollama would drop a part of a longer text, such as our rules, without an error. */
	private static int longestText(int context) {
		return (int) ((context - OLLAMA_OUTPUT_TOKENS) * CHARACTERS_PER_TOKEN);
	}

	/** Spring AI always sends "store: false", so OpenAI does not keep the conversation for later requests. */
	private static ChatModel openAi(Service service) {
		return OpenAiResponsesChatModel.builder().options(OpenAiResponsesChatOptions.builder()
				.baseUrl(service.url())
				.apiKey(service.key())
				.model(service.model())
				.reasoningEffort("low")
				.maxOutputTokens(MAX_OUTPUT_TOKENS)
				.outputSchema(REPLY_SCHEMA)
				.timeout(service.timeout())
				// The library would ask up to three times. AiService asks the next service instead.
				.maxRetries(0)
				.build()).build();
	}

	private static ChatModel anthropic(Service service) {
		return AnthropicChatModel.builder().options(AnthropicChatOptions.builder()
				.baseUrl(service.url())
				.apiKey(service.key())
				.model(service.model())
				.effort(OutputConfig.Effort.LOW)
				.maxTokens(MAX_OUTPUT_TOKENS)
				.outputSchema(REPLY_SCHEMA)
				.timeout(service.timeout())
				.maxRetries(0)
				.build()).build();
	}

	private static ChatModel ollama(Ollama settings) {
		JdkClientHttpRequestFactory http = new JdkClientHttpRequestFactory(
				HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(OLLAMA_CONNECT_TIMEOUT).build());
		http.setReadTimeout(settings.timeout());
		return OllamaChatModel.builder()
				.ollamaApi(OllamaApi.builder().baseUrl(settings.url())
						.restClientBuilder(RestClient.builder().requestFactory(http)).build())
				.options(OllamaChatOptions.builder()
						.model(settings.model())
						.numCtx(settings.context())
						.numPredict(OLLAMA_OUTPUT_TOKENS)
						.temperature(0.0)
						.disableThinking()
						.outputSchema(REPLY_SCHEMA)
						.build())
				// Spring AI would ask up to ten times.
				.retryTemplate(new RetryTemplate(RetryPolicy.withMaxRetries(0)))
				.build();
	}

	/** A short reason for the log. Never the message of the error, because it can repeat a part of the key. */
	static String reason(Throwable error) {
		if (error instanceof OpenAIServiceException e) {
			return "status " + e.statusCode() + " " + code(e.code().orElse(""));
		}
		if (error instanceof AnthropicServiceException e) {
			return "status " + e.statusCode() + " " + code(e.errorType().map(Object::toString).orElse(""));
		}
		if (error instanceof TransientAiException || error instanceof NonTransientAiException) {
			// From Ollama. The message begins with the status, for example "404 - ...".
			Matcher status = Pattern.compile("^\\d{3}\\b").matcher(String.valueOf(error.getMessage()));
			return "status " + (status.find() ? status.group() : "(unknown)");
		}
		Throwable cause = error.getCause() == null ? error : error.getCause();
		return cause instanceof InterruptedIOException || cause instanceof HttpTimeoutException ? "too slow"
				: cause.getClass().getSimpleName();
	}

	static boolean isRefusal(Throwable error) {
		return error instanceof OpenAIServiceException e && REFUSALS.contains(e.code().orElse(""));
	}

	private static String code(String code) {
		return code.matches("[a-z_]{1,50}") ? code : "(no code)";
	}
}
