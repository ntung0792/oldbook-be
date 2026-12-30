package com.oldbook.chat;

import java.io.InterruptedIOException;

import com.oldbook.store.ChatProperties;
import com.openai.errors.OpenAIServiceException;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.responses.OpenAiResponsesChatModel;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.stereotype.Component;

/** Prepares Spring AI for the AI service of OpenAI. Everything that is special about a service is only here. */
@Component
class AiProviders {

	/** Includes what the model thinks before it answers. */
	private static final int MAX_OUTPUT_TOKENS = 3000;

	/** The form in which the AI must answer, see {@link AiService.Reply}. */
	private static final String REPLY_SCHEMA = """
			{"type":"object",
			"properties":{"answer":{"type":"string"},"bookIds":{"type":"array","items":{"type":"integer"}}},
			"required":["answer","bookIds"],"additionalProperties":false}""";

	/** Null without a key. */
	private final ChatClient openAi;

	AiProviders(ChatProperties properties) {
		openAi = properties.openai().enabled() ? openAi(properties) : null;
	}

	ChatClient openAi() {
		return openAi;
	}

	/** Spring AI always sends "store: false", so OpenAI does not keep the conversation for later requests. */
	private static ChatClient openAi(ChatProperties properties) {
		return ChatClient.create(OpenAiResponsesChatModel.builder().options(OpenAiResponsesChatOptions.builder()
				.baseUrl(properties.openai().url())
				.apiKey(properties.openai().key())
				.model(properties.openai().model())
				.reasoningEffort("low")
				.maxOutputTokens(MAX_OUTPUT_TOKENS)
				.outputSchema(REPLY_SCHEMA)
				.timeout(properties.timeout())
				// The library would ask up to three times.
				.maxRetries(0)
				.build()).build());
	}

	/** A short reason for the log. Never the message of the error, because it can repeat a part of the key. */
	static String reason(Throwable error) {
		if (error instanceof OpenAIServiceException e) {
			return "status " + e.statusCode() + " " + code(e.code().orElse(""));
		}
		Throwable cause = error.getCause() == null ? error : error.getCause();
		return cause instanceof InterruptedIOException ? "too slow" : cause.getClass().getSimpleName();
	}

	private static String code(String code) {
		return code.matches("[a-z_]{1,50}") ? code : "(no code)";
	}
}
