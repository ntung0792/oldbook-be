package com.oldbook.chat;

import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.oldbook.catalog.CatalogueService;
import com.oldbook.chat.AiService.Message;
import com.oldbook.chat.AiService.Reply;
import com.oldbook.chat.AiService.UnavailableException;
import com.oldbook.chat.ChatController.ChatAnswer;
import com.oldbook.chat.ChatController.ChatInput;
import com.oldbook.chat.ChatContext.Context;
import com.oldbook.common.ApiException;
import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.common.Text;
import com.oldbook.knowledge.KnowledgeSearch;
import com.oldbook.knowledge.SearchResult;
import com.oldbook.knowledge.SearchResult.Mode;
import com.oldbook.store.ChatProperties;
import com.oldbook.store.StoreService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

/**
 * Answers one question with one request to the AI service. Nothing is saved. Do not add a transaction here: it would
 * keep a database connection while the AI is thinking.
 */
@Service
class ChatService {

	static final int MOST_AT_ONCE = 4;
	private static final int MOST_BOOKS_IN_ANSWER = 5;
	private static final String ALL_VISITORS = "all";

	/** Numbers of evidence that the AI wrote into the answer, in brackets or after the last sentence. */
	private static final Pattern NUMBERS =
			Pattern.compile("\\s*\\[[SC]\\d{1,2}(?:,\\s*[SC]\\d{1,2})*]|(?<=[.!?])(?:[\\s,]*\\b[SC]\\d{1,2})+\\.?\\s*$");

	private static final Logger log = LoggerFactory.getLogger(ChatService.class);

	private final Semaphore places = new Semaphore(MOST_AT_ONCE);
	private final ChatProperties properties;
	private final AttemptLimiter limiter;
	private final StoreService store;
	private final CatalogueService catalogue;
	private final KnowledgeSearch knowledge;
	private final ChatContext context;
	private final AiService ai;

	ChatService(ChatProperties properties, AttemptLimiter limiter, StoreService store, CatalogueService catalogue,
			KnowledgeSearch knowledge, ChatContext context, AiService ai) {
		this.properties = properties;
		this.limiter = limiter;
		this.store = store;
		this.catalogue = catalogue;
		this.knowledge = knowledge;
		this.context = context;
		this.ai = ai;
	}

	ChatAnswer answer(ChatInput input, String visitorId) {
		if (!properties.enabled()) {
			throw unavailable();
		}
		if (!places.tryAcquire()) {
			log.warn("Chat: too many questions at the same moment");
			throw unavailable();
		}
		try {
			limiter.count(Kind.CHAT, visitorId);
			countForAllVisitors();
			return ask(input);
		}
		catch (UnavailableException e) {
			throw unavailable();
		}
		catch (DataAccessException | TransactionException e) {
			// Its text could contain a part of the question.
			log.error("Chat: the database failed: {}", e.getClass().getSimpleName());
			throw unavailable();
		}
		finally {
			places.release();
		}
	}

	private void countForAllVisitors() {
		try {
			limiter.count(Kind.CHAT_ALL, ALL_VISITORS);
		}
		catch (ApiException e) {
			// Not this visitor's fault, so it is not the answer for asking too often.
			log.warn("Chat: the questions of all visitors have reached the limit of a day");
			throw unavailable();
		}
	}

	private ChatAnswer ask(ChatInput input) throws UnavailableException {
		long end = System.nanoTime() + properties.timeout().toNanos();
		SearchResult found = knowledge.find(input.question(),
				input.history().isEmpty() ? null : input.history().getLast().question());
		List<Long> ids = Stream.concat(found.books().stream(), ChatContext.mentionedIn(input.history()).stream())
				.distinct().toList();
		Context read = context.build(store.settings(), catalogue.countForSale(), found, catalogue.booksForSale(ids),
				input);
		String used = "no answer";
		try {
			Reply reply = ai.ask(read.instructions(), read.messages(), end);
			List<String> evidence = reply.evidence().stream()
					.filter(number -> read.books().containsKey(number) || read.policies().contains(number)).distinct().toList();
			String known = read.instructions() + "\n"
					+ read.messages().stream().map(Message::content).collect(Collectors.joining("\n"));
			used = evidence.isEmpty() ? "0" : String.join(",", evidence);
			String answer = NUMBERS.matcher(reply.answer()).replaceAll("");
			int amounts = Amounts.unknown(answer, known).size();
			if (amounts > 0) {
				log.warn("Chat: the answer has {} amounts that the AI was not told", amounts);
			}
			List<Long> recommended = reply.bookIds().stream().filter(read.books()::containsValue).distinct()
					.limit(MOST_BOOKS_IN_ANSWER).toList();
			// Read again, so price and condition are current. A book that was sold in the meantime has no card.
			// The website sends the answer back with the next question, where a longer one would be refused.
			return new ChatAnswer(Text.shorten(answer, ChatController.MAX_ANSWER),
					catalogue.cardsForSale(recommended));
		}
		finally {
			// The place of a book is its number: the first is S1.
			log.info("Chat: search={}, books {}, policy parts {}, left out {}, used={}",
					found.how() == Mode.HYBRID ? "hybrid" : "words reason=" + found.reason(), found.books(),
					found.policies().size(), read.leftOut(), used);
		}
	}

	private static ApiException unavailable() {
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "CHAT_UNAVAILABLE");
	}
}
