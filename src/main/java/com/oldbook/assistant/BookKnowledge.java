package com.oldbook.assistant;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.oldbook.assistant.AssistantUnavailable.Reason;
import com.oldbook.catalog.Book;
import com.oldbook.catalog.BookRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps the embedding on each available book in step with its text. Sold and deleted books need no
 * work here: the chatbot's query only reads available rows.
 */
@Component
class BookKnowledge {

	private static final Logger log = LoggerFactory.getLogger(BookKnowledge.class);
	private static final int BATCH = 20;
	private static final int LONGEST_TEXT = 6000;

	private record Pending(long id, String hash, String text) {
	}

	private final OpenAi openAi;
	private final AssistantProperties settings;
	private final BookRepository books;
	private final JdbcTemplate jdbc;
	private final TransactionTemplate transaction;
	private final Clock clock;
	private int failures;
	private Instant pausedUntil = Instant.EPOCH;

	BookKnowledge(OpenAi openAi, AssistantProperties settings, BookRepository books, JdbcTemplate jdbc,
			TransactionTemplate transaction, Clock clock) {
		this.openAi = openAi;
		this.settings = settings;
		this.books = books;
		this.jdbc = jdbc;
		this.transaction = transaction;
		this.clock = clock;
	}

	@Scheduled(fixedDelayString = "${assistant.sync-interval:10s}", initialDelayString = "${assistant.sync-interval:10s}")
	void refresh() {
		while (settings.ready() && refreshBatch()) {
			// until nothing is waiting
		}
	}

	/** Returns whether another batch is worth trying now. */
	synchronized boolean refreshBatch() {
		if (clock.instant().isBefore(pausedUntil)) {
			return false;
		}
		List<Pending> batch = pending();
		if (batch.isEmpty()) {
			return false;
		}
		List<float[]> vectors;
		try {
			vectors = openAi.embed(batch.stream().map(Pending::text).toList());
		}
		catch (AssistantUnavailable ex) {
			if (ex.reason() == Reason.FAILED) {
				pause();
				log.warn("Books could not be prepared for the chatbot; trying again after {}", pausedUntil);
			}
			if (ex.reason() == Reason.REFUSED) {
				failures = 0;
				batch.forEach(this::retryLater);
				log.warn("OpenAI refused the text of books {}; trying again later", batch.stream().map(Pending::id).toList());
			}
			return false;
		}
		failures = 0;
		for (int i = 0; i < batch.size(); i++) {
			// Changes nothing if the text was edited or the book deleted during the call.
			jdbc.update("""
					update book set embedding = ?::vector, embedded_hash = content_hash, embedded_model = ?,
					embed_attempts = 0, embed_after = null
					where id = ? and content_hash = ?""",
					literal(vectors.get(i)), settings.embeddingModel(), batch.get(i).id(), batch.get(i).hash());
		}
		return true;
	}

	private List<Pending> pending() {
		record Waiting(long id, int attempts) {
		}
		List<Waiting> waiting = jdbc.query("""
				select id, embed_attempts from book
				where status = 'AVAILABLE'
				  and (embedded_hash is distinct from content_hash or embedded_model is distinct from ?)
				  and (embed_after is null or embed_after <= ?)
				order by embed_attempts, id limit ?""",
				(row, n) -> new Waiting(row.getLong(1), row.getInt(2)),
				settings.embeddingModel(), Timestamp.from(clock.instant()), BATCH);
		if (waiting.isEmpty()) {
			return List.of();
		}
		if (failures >= 2) { // a different book each time, in case one of them causes the failures
			return load(List.of(waiting.get(failures % waiting.size()).id()));
		}
		// After two refusals a book is tried alone, so that one bad text cannot hold up the others.
		int count = waiting.getFirst().attempts() >= 2 ? 1 : waiting.size();
		List<Long> ids = waiting.stream().filter(w -> count == 1 || w.attempts() < 2).limit(count).map(Waiting::id).toList();
		return load(ids);
	}

	private List<Pending> load(List<Long> ids) {
		return transaction.execute(status -> books.findAllById(ids).stream().map(BookKnowledge::pending).toList());
	}

	private static Pending pending(Book book) {
		String text = book.knowledge();
		return new Pending(book.getId(), book.getContentHash(), text.substring(0, Math.min(text.length(), LONGEST_TEXT)));
	}

	/**
	 * The service did not work, which says nothing about the books. Everything waits, and after two
	 * failures only one book is tried each time, so that a long outage uses little of the budget. Four
	 * minutes at most, so that books are ready within 5 minutes once the service works again.
	 */
	private void pause() {
		pausedUntil = clock.instant().plus(wait(failures++));
	}

	/** The service refused this text. Each try costs budget, so in the end it is tried only hourly. */
	private void retryLater(Pending book) {
		Integer refusals = jdbc.query("select embed_attempts from book where id = ?",
				row -> row.next() ? row.getInt(1) : null, book.id());
		if (refusals == null) {
			return;
		}
		// Changes nothing if the text was edited meanwhile: the new text has not been refused.
		jdbc.update("update book set embed_attempts = embed_attempts + 1, embed_after = ? where id = ? and content_hash = ?",
				Timestamp.from(clock.instant().plus(refusals >= 10 ? Duration.ofHours(1) : wait(refusals))), book.id(), book.hash());
	}

	private static Duration wait(int earlier) {
		return Duration.ofSeconds(Math.min(240, 30L << Math.min(earlier, 3)));
	}

	static String literal(float[] vector) {
		StringBuilder text = new StringBuilder("[");
		for (int i = 0; i < vector.length; i++) {
			text.append(i == 0 ? "" : ",").append(vector[i]);
		}
		return text.append(']').toString();
	}
}
