package com.oldbook.chat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.oldbook.store.ChatProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.FinishReasonCategory;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Asks the AI through Spring AI and checks its answer. The log says how it went, but never contains a question, an
 * answer or a key.
 */
@Component
class AiService {

	/** @param role "user" for the visitor, "assistant" for the AI */
	record Message(String role, String content) {
	}

	/** The form in which the AI must answer. */
	record Reply(String answer, List<Long> bookIds) {
	}

	/** There is no usable answer. The reason is only for the log. */
	static class UnavailableException extends Exception {

		UnavailableException(String reason) {
			super(reason);
		}
	}

	private static final Logger log = LoggerFactory.getLogger(AiService.class);

	private final Duration timeout;
	private final AiProviders providers;
	private final JsonMapper json;

	AiService(ChatProperties properties, AiProviders providers, JsonMapper json) {
		this.timeout = properties.timeout();
		this.providers = providers;
		this.json = json;
	}

	/** Asks once. */
	Reply ask(String instructions, List<Message> messages) throws UnavailableException {
		long start = System.nanoTime();
		try {
			ChatResponse response = within(timeout, () -> providers.openAi().prompt().system(instructions)
					.messages(messages.stream().map(AiService::forSpring).toList()).call().chatResponse());
			Reply reply = reply(response);
			Usage usage = response.getMetadata().getUsage();
			log.info("Chat: answered after {}ms, tokens in {} (cached {}), out {}", milliseconds(start),
					usage.getPromptTokens(), usage.getCacheReadInputTokens(), usage.getCompletionTokens());
			return reply;
		}
		catch (UnavailableException e) {
			log.warn("Chat: no answer after {}ms: {}", milliseconds(start), e.getMessage());
			throw e;
		}
	}

	/** The timeouts of the libraries only end a silence. An answer that comes in small parts could take much longer. */
	private static <T> T within(Duration limit, Callable<T> request) throws UnavailableException {
		FutureTask<T> running = new FutureTask<>(request);
		Thread.ofVirtual().start(running);
		try {
			return running.get(limit.toNanos(), TimeUnit.NANOSECONDS);
		}
		catch (TimeoutException e) {
			throw new UnavailableException("too slow");
		}
		catch (ExecutionException e) {
			throw new UnavailableException(AiProviders.reason(e.getCause()));
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new UnavailableException("stopped");
		}
		finally {
			// Ends the request when nobody waits for it any more. Does nothing after an answer.
			running.cancel(true);
		}
	}

	private static org.springframework.ai.chat.messages.Message forSpring(Message message) {
		return message.role().equals("user") ? new UserMessage(message.content())
				: new AssistantMessage(message.content());
	}

	private Reply reply(ChatResponse response) throws UnavailableException {
		Generation result = response == null ? null : response.getResult();
		if (result == null) {
			throw new UnavailableException("empty answer");
		}
		FinishReasonCategory end = result.getMetadata().getFinishReasonCategory();
		if (end != FinishReasonCategory.COMPLETED) {
			// FILTERED means refused, and TRUNCATED means too long.
			throw new UnavailableException("answer " + end);
		}
		JsonNode reply = read(result.getOutput().getText());
		String answer = reply.path("answer").asString("").strip();
		if (answer.isEmpty()) {
			throw new UnavailableException("unusable answer");
		}
		return new Reply(answer, reply.path("bookIds").valueStream().filter(JsonNode::canConvertToLong)
				.map(JsonNode::asLong).toList());
	}

	/** Gives an empty object when the text is not JSON. */
	private JsonNode read(String text) {
		try {
			JsonNode node = json.readTree(text == null ? "" : text);
			return node == null ? json.createObjectNode() : node;
		}
		catch (JacksonException e) {
			return json.createObjectNode();
		}
	}

	private static long milliseconds(long start) {
		return (System.nanoTime() - start) / 1_000_000;
	}
}
