package com.oldbook.chat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import com.oldbook.ai.AiErrors;
import com.oldbook.chat.AiProviders.Provider;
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
 * Asks the AI services one after the other through Spring AI, until one gives a usable answer. The log says how it went,
 * but never contains a question, an answer or a key.
 */
@Component
class AiService {

	/** @param role "user" for the visitor, "assistant" for the AI */
	record Message(String role, String content) {
	}

	/**
	 * The form in which the AI must answer.
	 *
	 * @param evidence the numbers of the books and policy parts that it used, such as "S3" and "C1"
	 */
	record Reply(String answer, List<Long> bookIds, List<String> evidence) {
	}

	/** There is no usable answer. The reason is only for the log. */
	static class UnavailableException extends Exception {

		private final boolean askNext;

		UnavailableException(String reason, boolean askNext) {
			super(reason);
			this.askNext = askNext;
		}
	}

	private static final Logger log = LoggerFactory.getLogger(AiService.class);

	private final AiProviders providers;
	private final JsonMapper json;

	AiService(AiProviders providers, JsonMapper json) {
		this.providers = providers;
		this.json = json;
	}

	/**
	 * Asks each service at most once.
	 *
	 * @param end when the visitor stops waiting, as a value of System.nanoTime
	 */
	Reply ask(String instructions, List<Message> messages, long end) throws UnavailableException {
		List<org.springframework.ai.chat.messages.Message> conversation = messages.stream().map(AiService::forSpring)
				.toList();
		String known = instructions + "\n" + messages.stream().map(Message::content).collect(Collectors.joining("\n"));
		int length = instructions.length() + messages.stream().mapToInt(message -> message.content().length()).sum();
		for (Provider provider : providers.active()) {
			Duration left = Duration.ofNanos(end - System.nanoTime());
			if (!left.isPositive()) {
				break;
			}
			if (length > provider.longestText()) {
				log.warn("Chat: {} not asked, because {} characters are too long for it", provider.name(), length);
				continue;
			}
			long start = System.nanoTime();
			try {
				ChatResponse response = within(left.compareTo(provider.timeout()) < 0 ? left : provider.timeout(),
						() -> provider.client().prompt().system(instructions).messages(conversation).call().chatResponse());
				Reply reply = reply(response, known);
				Usage usage = response.getMetadata().getUsage();
				log.info("Chat: {} answered after {}ms, tokens in {} (cached {}), out {}, estimated in {}", provider.name(),
						milliseconds(start), usage.getPromptTokens(), usage.getCacheReadInputTokens(),
						usage.getCompletionTokens(), ChatContext.tokens(length));
				return reply;
			}
			catch (UnavailableException e) {
				log.warn("Chat: no answer from {} after {}ms: {}", provider.name(), milliseconds(start), e.getMessage());
				if (!e.askNext) {
					throw e;
				}
			}
		}
		throw new UnavailableException("no service answered", false);
	}

	/** The libraries only know the time of their own service. The next one often gets less, because time has passed. */
	private static <T> T within(Duration limit, Callable<T> request) throws UnavailableException {
		FutureTask<T> running = new FutureTask<>(request);
		Thread.ofVirtual().start(running);
		try {
			return running.get(limit.toNanos(), TimeUnit.NANOSECONDS);
		}
		catch (TimeoutException e) {
			throw new UnavailableException("too slow", true);
		}
		catch (ExecutionException e) {
			throw new UnavailableException(AiErrors.reason(e.getCause()), !AiProviders.isRefusal(e.getCause()));
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new UnavailableException("stopped", false);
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

	/** @param known everything that the AI has read */
	private Reply reply(ChatResponse response, String known) throws UnavailableException {
		Generation result = response == null ? null : response.getResult();
		// Spring AI gives no result at all when Anthropic refuses.
		if (result == null || result.getMetadata().getFinishReasonCategory() == FinishReasonCategory.FILTERED) {
			// What one AI refuses is not given to another.
			throw new UnavailableException("refused", false);
		}
		if (result.getMetadata().getFinishReasonCategory() != FinishReasonCategory.COMPLETED) {
			throw new UnavailableException("answer " + result.getMetadata().getFinishReasonCategory(), true);
		}
		JsonNode reply = read(result.getOutput().getText());
		String answer = reply.path("answer").asString("").strip();
		if (answer.isEmpty()) {
			throw new UnavailableException("unusable answer", true);
		}
		int amounts = Amounts.unknown(answer, known).size();
		if (amounts > 0) {
			// An invented price would mislead the visitor.
			throw new UnavailableException("unusable answer, " + amounts + " amounts that the AI was not told", true);
		}
		return new Reply(answer, reply.path("bookIds").valueStream().filter(JsonNode::canConvertToLong)
				.map(JsonNode::asLong).toList(),
				reply.path("evidence").valueStream().filter(JsonNode::isString).map(JsonNode::asString).toList());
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
