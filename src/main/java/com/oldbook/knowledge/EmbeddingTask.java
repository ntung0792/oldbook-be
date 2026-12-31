package com.oldbook.knowledge;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;

import com.oldbook.ai.AiErrors;
import com.oldbook.knowledge.EmbeddingQueue.State;
import com.oldbook.knowledge.EmbeddingQueue.Waiting;
import com.oldbook.knowledge.Embeddings.UnusableVectorException;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Gets the vectors in the background, so neither the owner nor customers ever wait for them. Until a text has its
 * vector, it is found by its words.
 */
@Component
class EmbeddingTask {

	private static final Logger log = LoggerFactory.getLogger(EmbeddingTask.class);

	private static final int GROUP = 32;
	private static final Duration PAUSE = Duration.ofMinutes(1);
	private static final Duration LONG_TIME = Duration.ofHours(1);
	private static final Duration BETWEEN_CHECKS = Duration.ofMinutes(10);

	/** After so many refused texts and no accepted one, the texts are probably not the reason. */
	private static final int REFUSED_IN_A_ROW = 3;

	/** Wrong key, no permission, unknown model, too many requests: true for every text. */
	private static final Set<Integer> SERVICE_PROBLEMS = Set.of(401, 403, 404, 429);

	private final EmbeddingQueue queue;
	private final Embeddings embeddings;
	private volatile Instant pausedUntil = Instant.MIN;
	private volatile State state = new State(0, 0, Duration.ZERO);
	private Instant nextWarning = Instant.MIN;
	/** Some vectors of another model could not be removed yet. */
	private volatile boolean otherModelsLeft;
	/** Ollama had a problem, and the texts that failed because of it were not tried again yet. */
	private boolean outage;
	private Instant nextCheck = Instant.MIN;

	EmbeddingTask(EmbeddingQueue queue, Embeddings embeddings, MeterRegistry measurements) {
		this.queue = queue;
		this.embeddings = embeddings;
		if (embeddings.enabled()) {
			Gauge.builder("knowledge.documents", () -> state.waiting()).tag("status", "waiting").register(measurements);
			Gauge.builder("knowledge.documents", () -> state.failed()).tag("status", "failed").register(measurements);
			Gauge.builder("knowledge.documents.oldest.waiting", () -> state.oldest().toSeconds()).baseUnit("seconds")
					.register(measurements);
		}
	}

	@EventListener(ApplicationReadyEvent.class)
	void removeOtherModels() {
		if (embeddings.enabled()) {
			int removed = queue.removeOtherModels(embeddings.modelId());
			if (removed > 0) {
				log.info("The model for the search by meaning is now {}. {} texts get a new vector.",
						embeddings.modelId(), removed);
			}
			otherModelsLeft = queue.hasOtherModels(embeddings.modelId());
		}
	}

	@Scheduled(initialDelayString = "${embedding.check-every}", fixedDelayString = "${embedding.check-every}")
	void work() {
		if (otherModelsLeft) {
			removeOtherModels();
		}
		if (!embeddings.enabled() || Instant.now().isBefore(pausedUntil)) {
			return;
		}
		try {
			embeddings.loadIfNeeded();
		}
		catch (RuntimeException e) {
			log.warn("The model for the search by meaning cannot be loaded: {}", Embeddings.reason(e));
			outage = true;
			pausedUntil = Instant.now().plus(PAUSE);
			return;
		}
		retryAfterOutage();
		List<Waiting> group = queue.take(GROUP);
		while (!group.isEmpty()) {
			if (!embed(group)) {
				// A long failure must not cost many requests.
				pausedUntil = Instant.now().plus(PAUSE);
				return;
			}
			group = queue.take(GROUP);
		}
	}

	/**
	 * After a long failure of Ollama, the texts do not have to wait for the comparison of the next day. Without a
	 * failure, they were refused themselves, and trying them again and again would never end.
	 */
	private void retryAfterOutage() {
		if (!embeddings.isOllama() || state.failed() == 0 || Instant.now().isBefore(nextCheck)) {
			return;
		}
		nextCheck = Instant.now().plus(BETWEEN_CHECKS);
		try {
			embeddings.tryModel();
		}
		catch (RuntimeException e) {
			log.warn("The model for the search by meaning still has a problem: {}", Embeddings.reason(e));
			outage = true;
			return;
		}
		if (outage) {
			log.info("The model for the search by meaning works again. {} failed texts are tried again.",
					queue.retryFailed());
			outage = false;
		}
	}

	/** Returns false when the service has a problem. */
	private boolean embed(List<Waiting> group) {
		try {
			save(group);
			return true;
		}
		catch (RuntimeException e) {
			if (group.size() > 1 && canBeOneText(e)) {
				return embedOneByOne(group);
			}
			log.warn("No vectors for {} texts: {}", group.size(), Embeddings.reason(e));
			fail(group, e);
			return canBeOneText(e);
		}
	}

	/** So one bad text does not stop the others of its group. */
	private boolean embedOneByOne(List<Waiting> group) {
		int refused = 0;
		boolean saved = false;
		for (int i = 0; i < group.size(); i++) {
			try {
				save(group.subList(i, i + 1));
				saved = true;
			}
			catch (RuntimeException e) {
				refused++;
				if (!canBeOneText(e) || !saved && refused == REFUSED_IN_A_ROW) {
					log.warn("No vectors for {} texts: {}", group.size() - i, Embeddings.reason(e));
					fail(group.subList(i, group.size()), e);
					return false;
				}
				log.warn("No vector for text {}: {}", group.get(i).id(), Embeddings.reason(e));
				fail(group.subList(i, i + 1), e);
			}
		}
		return true;
	}

	private void save(List<Waiting> group) {
		List<float[]> vectors = embeddings.of(group.stream().map(Waiting::content).toList());
		for (int i = 0; i < group.size(); i++) {
			queue.save(group.get(i), vectors.get(i), embeddings.modelId());
		}
		if (outage && queue.state().failed() == 0) {
			// It was short. A text that is refused later has nothing to do with it.
			outage = false;
		}
	}

	private void fail(List<Waiting> group, RuntimeException error) {
		if (!canBeOneText(error)) {
			outage = true;
		}
		for (Waiting document : group) {
			if (queue.fail(document)) {
				log.warn("Text {} has no vector after {} attempts: {}. The store tries again within a day.",
						document.id(), document.attempts(), Embeddings.reason(error));
			}
		}
	}

	/** Some services also answer 500 to a single text. A group that is too slow can be possible one by one. */
	private static boolean canBeOneText(RuntimeException error) {
		OptionalInt status = AiErrors.status(error);
		return error instanceof UnusableVectorException || AiErrors.isTooSlow(error)
				|| status.isPresent() && !SERVICE_PROBLEMS.contains(status.getAsInt());
	}

	/** Makes it visible when texts wait for a long time. */
	@Scheduled(fixedDelayString = "PT1M")
	void measure() {
		if (!embeddings.enabled()) {
			return;
		}
		state = queue.state();
		if (state.oldest().compareTo(LONG_TIME) > 0 && Instant.now().isAfter(nextWarning)) {
			log.warn("{} texts wait for a vector, the oldest for {} minutes. Until then, they are found only by words.",
					state.waiting(), state.oldest().toMinutes());
			nextWarning = Instant.now().plus(LONG_TIME);
		}
	}
}
