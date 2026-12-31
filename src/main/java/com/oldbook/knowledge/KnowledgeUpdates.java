package com.oldbook.knowledge;

import java.util.List;

import com.oldbook.catalog.BookSaved;
import com.oldbook.catalog.CategoryRenamed;
import com.oldbook.store.SettingsSaved;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Decides when the documents are updated. The methods for announcements run in the transaction of the change itself, so
 * either both are saved or nothing. Deleted books need no announcement: the database deletes their documents.
 */
@Component
class KnowledgeUpdates {

	private static final Logger log = LoggerFactory.getLogger(KnowledgeUpdates.class);

	private final KnowledgeDocuments documents;
	private final EmbeddingQueue queue;

	KnowledgeUpdates(KnowledgeDocuments documents, EmbeddingQueue queue) {
		this.documents = documents;
		this.queue = queue;
	}

	@EventListener
	void on(BookSaved event) {
		documents.updateBooks(List.of(event.bookId()));
	}

	@EventListener
	void on(CategoryRenamed event) {
		documents.updateBooksOfCategory(event.categoryId());
	}

	@EventListener
	void on(SettingsSaved event) {
		documents.updatePolicies();
	}

	/**
	 * Repairs what is missing or different, at every start and once a day. It also makes the first documents of an
	 * existing store. The store works without it, so a failure is only logged.
	 */
	@EventListener(ApplicationReadyEvent.class)
	@Scheduled(initialDelayString = "P1D", fixedDelayString = "P1D")
	void compare() {
		try {
			int repaired = 0;
			var group = documents.compareBooks(0);
			while (group.last() != null) {
				if (!group.different().isEmpty()) {
					documents.updateBooks(group.different());
					repaired += group.different().size();
				}
				group = documents.compareBooks(group.last());
			}
			documents.updatePolicies();
			int retried = queue.retryFailed();
			if (repaired > 0 || retried > 0) {
				log.info("Compared the knowledge of the chatbot: updated {} books, {} failed texts are tried again.",
						repaired, retried);
			}
		}
		catch (RuntimeException e) {
			log.error("Could not compare the knowledge of the chatbot with the books and policies.", e);
		}
	}
}
