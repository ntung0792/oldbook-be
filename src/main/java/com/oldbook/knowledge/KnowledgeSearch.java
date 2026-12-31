package com.oldbook.knowledge;

import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.oldbook.common.PersonalData;
import com.oldbook.knowledge.SearchQueries.NamedBook;
import com.oldbook.knowledge.SearchResult.Extreme;
import com.oldbook.knowledge.SearchResult.Mode;
import com.oldbook.knowledge.SearchResult.Reason;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Finds the few books that fit a question, and orders the parts of the policies, by words and by meaning. When the
 * search by meaning fails, the words go on alone, and the result says so. Do not add a transaction here: it would keep a
 * database connection while the embedding service is working.
 */
@Service
public class KnowledgeSearch {

	private static final Logger log = LoggerFactory.getLogger(KnowledgeSearch.class);

	/** @param failure null when the search by meaning worked */
	private record Meaning(List<Long> books, List<Long> policies, Reason failure) {

		static Meaning failed(Reason reason) {
			return new Meaning(List.of(), List.of(), reason);
		}
	}

	private final SearchQueries queries;
	private final Embeddings embeddings;
	private final SearchProperties limits;
	private final MeterRegistry measurements;

	KnowledgeSearch(SearchQueries queries, Embeddings embeddings, SearchProperties limits,
			MeterRegistry measurements) {
		this.queries = queries;
		this.embeddings = embeddings;
		this.limits = limits;
		this.measurements = measurements;
	}

	/**
	 * @param earlier the question before this one, or null. It helps with "Còn cuốn nào khác giống vậy không?"
	 * @throws org.springframework.dao.DataAccessException when the database cannot search at all
	 */
	public SearchResult find(String question, String earlier) {
		QuestionText wish = QuestionText.of(question);
		// "Còn cuốn nào khác không?" has hardly any words of its own.
		QuestionText words = wish.words().isEmpty() && earlier != null ? QuestionText.of(earlier) : wish;

		List<NamedBook> named = queries.booksByName(question, wish);
		List<Long> booksByWords = queries.booksByWords(words, wish);
		List<Long> policiesByWords = queries.policiesByWords(words);
		Meaning meaning = byMeaning(question, earlier, wish);

		Set<Long> titles = named.stream().filter(book -> QuestionText.contains(question, book.title()))
				.map(NamedBook::id).collect(Collectors.toCollection(LinkedHashSet::new));
		Set<Long> authors = named.stream()
				.filter(book -> !titles.contains(book.id()) && QuestionText.contains(question, book.author()))
				.map(NamedBook::id).collect(Collectors.toCollection(LinkedHashSet::new));
		List<NamedBook> meant = named.stream()
				.filter(book -> titles.contains(book.id()) || authors.contains(book.id())).toList();
		List<Long> categories = wish.extreme() == null ? List.of() : queries.categoriesIn(question);
		List<Long> extremes = wish.extreme() == null ? List.of() : extremes(wish, meant, categories);
		boolean ofTheStore = !extremes.isEmpty() && meant.isEmpty() && categories.isEmpty() && !wish.hasPriceLimit();

		List<Long> books = Ranking.choose(extremes, titles, authors,
				Ranking.combine(booksByWords, meaning.books()), limits.books());
		// The policies are short, so the parts that the search did not find follow at the end instead of being lost.
		List<Long> policies = Stream.concat(Ranking.combine(policiesByWords, meaning.policies()).stream(),
				queries.policies().stream()).distinct().toList();
		Mode how = meaning.failure() == null ? Mode.HYBRID : Mode.WORDS_ONLY;
		measurements.counter("knowledge.search", "mode", how.name(), "reason",
				meaning.failure() == null ? "NONE" : meaning.failure().name()).increment();
		return new SearchResult(how, meaning.failure(), books, queries.contents(policies),
				ofTheStore ? wish.extreme() : null);
	}

	/** Among the books whose names are in the question, otherwise among all or those of a named category. */
	private List<Long> extremes(QuestionText wish, List<NamedBook> named, List<Long> categories) {
		if (named.isEmpty()) {
			return queries.booksByPrice(wish, categories, limits.books());
		}
		Comparator<NamedBook> byPrice = Comparator.comparingInt(NamedBook::price);
		return named.stream().sorted(wish.extreme() == Extreme.CHEAPEST ? byPrice : byPrice.reversed())
				.map(NamedBook::id).toList();
	}

	private Meaning byMeaning(String question, String earlier, QuestionText wish) {
		if (!embeddings.enabled()) {
			return Meaning.failed(Reason.OFF);
		}
		List<float[]> vectors;
		try {
			vectors = embeddings.ofQuestion(earlier == null ? List.of(PersonalData.hide(question))
					: List.of(PersonalData.hide(question), PersonalData.hide(earlier + "\n" + question)));
		}
		catch (RuntimeException e) {
			log.warn("Search by words only, because the embedding service failed: {}", Embeddings.reason(e));
			return Meaning.failed(Reason.SERVICE);
		}
		try {
			List<Long> books = queries.booksByMeaning(vectors, embeddings.modelId(), wish);
			List<Long> policies = queries.policiesByMeaning(vectors, embeddings.modelId());
			if (books.isEmpty() && policies.isEmpty() && !queries.hasVectors(embeddings.modelId())) {
				log.warn("Search by words only, because no text has a vector yet");
				return Meaning.failed(Reason.NO_VECTORS);
			}
			return new Meaning(books, policies, null);
		}
		catch (RuntimeException e) {
			log.warn("Search by words only, because the search by meaning failed: {}", e.getClass().getSimpleName());
			return Meaning.failed(Reason.VECTOR_SEARCH);
		}
	}
}
