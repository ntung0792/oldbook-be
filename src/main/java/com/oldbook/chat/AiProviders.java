package com.oldbook.chat;

import java.io.InterruptedIOException;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.OutputConfig;
import com.oldbook.store.ChatProperties;
import com.oldbook.store.ChatProperties.Service;
import com.openai.errors.OpenAIServiceException;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.responses.OpenAiResponsesChatModel;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.stereotype.Component;

/** Prepares Spring AI for each AI service. Everything that is different between the services is only here. */
@Component
class AiProviders {

	/** @param timeout the longest time for the answer of this service */
	record Provider(String name, ChatClient client, Duration timeout) {
	}

	/** Includes what the model thinks before it answers. */
	private static final int MAX_OUTPUT_TOKENS = 3000;

	/** The form in which the AI must answer, see {@link AiService.Reply}. */
	private static final String REPLY_SCHEMA = """
			{"type":"object",
			"properties":{"answer":{"type":"string"},"bookIds":{"type":"array","items":{"type":"integer"}}},
			"required":["answer","bookIds"],"additionalProperties":false}""";

	/** With these codes, OpenAI refuses a question before its model has read it. */
	private static final Set<String> REFUSALS = Set.of("invalid_prompt", "content_policy_violation");

	private final List<Provider> active;

	AiProviders(ChatProperties properties) {
		active = properties.providers().stream().filter(name -> properties.service(name).enabled())
				.map(name -> provider(name, properties.service(name))).toList();
	}

	/** The services with a key, in the order in which they are asked. */
	List<Provider> active() {
		return active;
	}

	private static Provider provider(String name, Service service) {
		ChatModel model = name.equals("openai") ? openAi(service) : anthropic(service);
		return new Provider(name, ChatClient.create(model), service.timeout());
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

	/** A short reason for the log. Never the message of the error, because it can repeat a part of the key. */
	static String reason(Throwable error) {
		if (error instanceof OpenAIServiceException e) {
			return "status " + e.statusCode() + " " + code(e.code().orElse(""));
		}
		if (error instanceof AnthropicServiceException e) {
			return "status " + e.statusCode() + " " + code(e.errorType().map(Object::toString).orElse(""));
		}
		Throwable cause = error.getCause() == null ? error : error.getCause();
		return cause instanceof InterruptedIOException ? "too slow" : cause.getClass().getSimpleName();
	}

	static boolean isRefusal(Throwable error) {
		return error instanceof OpenAIServiceException e && REFUSALS.contains(e.code().orElse(""));
	}

	private static String code(String code) {
		return code.matches("[a-z_]{1,50}") ? code : "(no code)";
	}
}
