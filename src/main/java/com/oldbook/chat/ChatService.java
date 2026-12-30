package com.oldbook.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;

import com.oldbook.catalog.BookForSale;
import com.oldbook.catalog.CatalogueService;
import com.oldbook.chat.AiService.Message;
import com.oldbook.chat.AiService.Reply;
import com.oldbook.chat.AiService.UnavailableException;
import com.oldbook.chat.ChatController.ChatAnswer;
import com.oldbook.chat.ChatController.ChatInput;
import com.oldbook.chat.ChatController.Turn;
import com.oldbook.common.ApiException;
import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.common.PersonalData;
import com.oldbook.store.ChatProperties;
import com.oldbook.store.StoreService;
import com.oldbook.store.StoreSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Answers one question with one request to the AI service. Nothing is saved. Do not add a transaction here: it would
 * keep a database connection while the AI is thinking.
 */
@Service
class ChatService {

	static final int MOST_AT_ONCE = 4;
	private static final int MOST_BOOKS_IN_ANSWER = 5;
	private static final String ALL_VISITORS = "all";

	private static final Logger log = LoggerFactory.getLogger(ChatService.class);

	private final Semaphore places = new Semaphore(MOST_AT_ONCE);
	private final ChatProperties properties;
	private final AttemptLimiter limiter;
	private final StoreService store;
	private final CatalogueService catalogue;
	private final ChatContext context;
	private final AiService ai;
	private final JsonMapper json;

	ChatService(ChatProperties properties, AttemptLimiter limiter, StoreService store, CatalogueService catalogue,
			ChatContext context, AiService ai, JsonMapper json) {
		this.properties = properties;
		this.limiter = limiter;
		this.store = store;
		this.catalogue = catalogue;
		this.context = context;
		this.ai = ai;
		this.json = json;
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
		StoreSettings settings = store.settings();
		List<BookForSale> available = catalogue.booksForSale();
		Set<Long> shown = shownIn(input.history());
		List<BookForSale> books = BookChooser.choose(available, shown, latestQuestions(input));

		Reply reply = ai.ask(context.build(settings, books, available.size(), shown), messages(input));

		Set<Long> known = books.stream().map(BookForSale::id).collect(Collectors.toSet());
		List<Long> recommended = reply.bookIds().stream().filter(known::contains).distinct()
				.limit(MOST_BOOKS_IN_ANSWER).toList();
		// Read again, so price and condition are current. A book that was sold in the meantime has no card.
		return new ChatAnswer(shorten(reply.answer()), catalogue.cardsForSale(recommended));
	}

	private static Set<Long> shownIn(List<Turn> history) {
		return history.stream().flatMap(turn -> turn.bookIds().stream()).collect(Collectors.toSet());
	}

	private static List<String> latestQuestions(ChatInput input) {
		return input.history().isEmpty() ? List.of(input.question())
				: List.of(input.question(), input.history().getLast().question());
	}

	private List<Message> messages(ChatInput input) {
		List<Message> messages = new ArrayList<>();
		for (Turn turn : input.history()) {
			messages.add(new Message("user", PersonalData.hide(turn.question())));
			// In the form of its own answers, so the AI knows which books "cuốn đó" can mean.
			messages.add(new Message("assistant",
					json.writeValueAsString(new Reply(PersonalData.hide(turn.answer()), turn.bookIds()))));
		}
		messages.add(new Message("user", PersonalData.hide(input.question())));
		return messages;
	}

	/** The website sends the answer back with the next question, where a longer one would be refused. */
	private static String shorten(String answer) {
		return answer.length() <= ChatController.MAX_ANSWER ? answer
				: answer.substring(0, ChatController.MAX_ANSWER - 1) + "…";
	}

	private static ApiException unavailable() {
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "CHAT_UNAVAILABLE");
	}
}
