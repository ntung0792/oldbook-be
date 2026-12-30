package com.oldbook.chat;

import static com.oldbook.chat.EvaluationData.QUESTIONS;
import static com.oldbook.chat.EvaluationData.SIZES;
import static com.oldbook.chat.EvaluationData.SMALL;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.oldbook.IntegrationTest;
import com.oldbook.catalog.BookForSale;
import com.oldbook.chat.ChatController.ChatInput;
import com.oldbook.chat.EvaluatedSearch.Found;
import com.oldbook.chat.EvaluationData.Kind;
import com.oldbook.chat.EvaluationData.Mark;
import com.oldbook.chat.EvaluationData.Question;
import com.oldbook.chat.EvaluationData.TestBook;
import com.oldbook.knowledge.NewSearch;
import com.oldbook.knowledge.NewSearch.Catalogue;
import com.oldbook.knowledge.SearchResult;
import com.oldbook.knowledge.SearchResult.Mode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Measures how good a search is. Its name does not end with "Test", so it only runs when it is asked for:
 *
 * <pre>./mvnw test -Dtest=SearchEvaluation</pre>
 *
 * The tables are printed and saved in target/search-evaluation.md. It needs Docker and Ollama with bge-m3, or another
 * model, see src/test/resources/evaluation/README.md.
 */
@IntegrationTest
class SearchEvaluation {

	private static final int CONTEXT_BOOKS = 12;
	private static final int FIRST = 5;
	private static final int POLICY_PARTS = 3;

	private static final int SEARCHES = 200;
	/** Questions with known right books. */
	private static final List<Kind> KINDS =
			List.of(Kind.EXACT, Kind.NO_ACCENTS, Kind.MEANING, Kind.PRICE, Kind.EXTREME, Kind.FOLLOW_UP);

	private record Result(Question question, Found found) {
	}

	@Autowired
	JdbcClient jdbc;

	@Autowired
	NamedParameterJdbcTemplate batch;

	@Autowired
	ChatContext context;

	private final Map<Long, TestBook> books = EvaluationData.BOOKS.stream()
			.collect(Collectors.toMap(EvaluationData::id, book -> book));
	private final Map<String, Boolean> marks = EvaluationData.MARKS.stream()
			.collect(Collectors.toMap(mark -> mark.question() + mark.book(), Mark::fits));
	private final TreeSet<String> unmarked = new TreeSet<>();
	private final Map<String, List<Result>> results = new HashMap<>();

	@Test
	void measure() throws Exception {
		Map<String, String> settings = System.getenv();
		Catalogue catalogue = new Catalogue(jdbc, batch, settings.getOrDefault("EVALUATION_PROVIDER", "ollama"),
				settings.getOrDefault("OPENAI_API_KEY", ""), settings.getOrDefault("OLLAMA_URL", "http://localhost:11434"));
		List<EvaluatedSearch> searches = List.of(new TodaysSearch(CONTEXT_BOOKS), new NewSearch(catalogue, NewSearch.Kind.WORDS),
				new NewSearch(catalogue, NewSearch.Kind.MEANING), new NewSearch(catalogue, NewSearch.Kind.HYBRID));
		// The database grows, so everything about a catalogue is measured before the next one.
		StringBuilder times = new StringBuilder();
		StringBuilder missing = new StringBuilder();
		for (int size : SIZES) {
			for (EvaluatedSearch search : searches) {
				results.put(search.name() + size, run(search, size));
			}
			missing.append(missing(searches.getLast(), size));
			List<Double> sorted = catalogue.times(size, SEARCHES);
			times.append(String.format(Locale.ROOT, "| %,d | %.0f ms | %.0f ms | %.0f ms |%n", size,
					sorted.get(SEARCHES / 2), sorted.get(SEARCHES * 95 / 100), sorted.getLast()));
		}
		StringBuilder text = new StringBuilder("Model: ").append(catalogue.model()).append("\n\n## A. Quality with the ").append(SMALL).append(" sample books\n\n");
		text.append(table(searches, List.of(SMALL)));
		text.append("\n## B. Behavior with more books. A hint only, says nothing about quality in the real store\n\n");
		text.append(table(searches, SIZES.subList(1, SIZES.size())));
		text.append("\n## Right books that the hybrid search has not among the first ").append(CONTEXT_BOOKS).append("\n\n");
		text.append(missing).append("\n## Time of the hybrid search, ").append(SEARCHES)
				.append(" searches, four at once, without the request to the embedding service\n\n")
				.append("| Books | Middle | Slowest 5% | Slowest |\n|---|---|---|---|\n").append(times);
		Files.writeString(Path.of("target/search-evaluation.md"), text);
		// Without the name of the search, so the marks are not influenced by it.
		Files.write(Path.of("target/search-evaluation-unmarked.txt"), unmarked);
		System.out.println(text);
		System.out.println(unmarked.size() + " results of topics have no mark yet.");
	}

	private String table(List<EvaluatedSearch> searches, List<Integer> sizes) {
		StringBuilder text = new StringBuilder("Recall@").append(CONTEXT_BOOKS).append(" (Recall@").append(FIRST)
				.append(")\n\n| Search | Books |");
		KINDS.forEach(kind -> text.append(" ").append(kind).append(" |"));
		text.append(" Policies, Recall@3 | Topics, Precision@5 | MRR of names | Not for sale | Context, middle and largest")
				.append(" |\n").append("|---".repeat(KINDS.size() + 7)).append("|\n");
		for (int size : sizes) {
			for (EvaluatedSearch search : searches) {
				List<Result> results = this.results.get(search.name() + size);
				text.append("| ").append(search.name()).append(" | ").append(size).append(" |");
				for (Kind kind : KINDS) {
					List<Result> some = of(results, kind);
					text.append(" ").append(percent(some, result -> recall(result, size, CONTEXT_BOOKS))).append(" (")
							.append(percent(some, result -> recall(result, size, FIRST))).append(") |");
				}
				text.append(" ").append(percent(of(results, Kind.POLICY), SearchEvaluation::policyRecall)).append(" | ")
						.append(precision(of(results, Kind.TOPIC), size)).append(" | ").append(names(results, size))
						.append(" | ").append(notForSale(results)).append(" | ").append(context(results, size))
						.append(" |\n");
			}
		}
		return text.toString();
	}

	private List<Result> run(EvaluatedSearch search, int size) {
		search.prepare(size);
		return QUESTIONS.stream().filter(question -> question.isFor(size))
				// Some questions ask for a book that only the largest catalogue has.
				.filter(question -> !KINDS.contains(question.kind()) || !right(question, size).isEmpty())
				.map(question -> new Result(question, complete(search.find(question), question, size))).toList();
	}

	/** The AI also reads the books that the conversation mentioned, so they count as found. */
	private static Found complete(Found found, Question question, int size) {
		return new Found(Stream.concat(EvaluationData.BOOKS.stream().limit(size)
				.filter(book -> question.shown().contains(book.title())).map(EvaluationData::id), found.books().stream())
				.distinct().toList(), found.policies());
	}

	/** Everything that the AI would read, without the conversation. */
	private int contextSize(Result result, int size) {
		List<BookForSale> forSale = EvaluationData.forSale(size);
		return context.build(EvaluationData.STORE, forSale.size(),
				new SearchResult(Mode.HYBRID, null, result.found().books(), result.found().policies(), null),
				forSale.stream().filter(book -> result.found().books().contains(book.id())).toList(),
				new ChatInput(result.question().question(), List.of())).instructions().length();
	}

	private static List<Result> of(List<Result> results, Kind kind) {
		return results.stream().filter(result -> result.question().kind() == kind).toList();
	}

	/** Share of the right books that were found. With more right books than places, all places filled is 100%. */
	private double recall(Result result, int size, int places) {
		List<String> right = right(result.question(), size);
		long found = titles(result, places).stream().filter(right::contains).count();
		return (double) found / Math.min(places, right.size());
	}

	private static double policyRecall(Result result) {
		return result.found().policies().stream().limit(POLICY_PARTS)
				.anyMatch(part -> part.contains(result.question().policy())) ? 1 : 0;
	}

	/** 1 when the first book is right, 1/2 when only the second is, and so on. */
	private String names(List<Result> results, int size) {
		double points = results.stream()
				.filter(result -> result.question().kind() == Kind.EXACT || result.question().kind() == Kind.NO_ACCENTS)
				.mapToDouble(result -> {
					List<String> titles = titles(result, Integer.MAX_VALUE);
					List<String> right = right(result.question(), size);
					return IntStream.range(0, titles.size()).filter(i -> right.contains(titles.get(i))).findFirst()
							.stream().mapToDouble(i -> 1.0 / (i + 1)).findFirst().orElse(0);
				}).average().orElse(0);
		return String.format(Locale.ROOT, "%.2f", points);
	}

	/** Fewer than 5 results count like results that do not fit. */
	private String precision(List<Result> results, int size) {
		if (size != SMALL && size != SIZES.getLast()) {
			return "not marked";
		}
		int fitting = 0;
		boolean complete = true;
		for (Result result : results) {
			for (long id : result.found().books().stream().limit(FIRST).toList()) {
				TestBook book = books.get(id);
				Boolean mark = marks.get(result.question().id() + book.name());
				if (mark == null) {
					complete = false;
					unmarked.add("%d | %s | %s | %s | %s".formatted(result.question().id(), result.question().question(),
							book.name(), book.category(), book.description()));
				}
				else if (mark) {
					fitting++;
				}
			}
		}
		return complete ? Math.round(100.0 * fitting / (FIRST * results.size())) + "%" : "marks are missing";
	}

	private long notForSale(List<Result> results) {
		return results.stream().flatMap(result -> result.found().books().stream()).map(books::get)
				.filter(book -> !book.isForSale()).count();
	}

	private String context(List<Result> results, int size) {
		List<Integer> sizes = results.stream().map(result -> contextSize(result, size)).sorted().toList();
		return String.format(Locale.ROOT, "%,d and %,d characters", sizes.get(sizes.size() / 2), sizes.getLast());
	}

	private String missing(EvaluatedSearch search, int size) {
		List<String> lines = new ArrayList<>();
		for (Result result : results.get(search.name() + size)) {
			List<String> missing = new ArrayList<>(right(result.question(), size));
			missing.removeAll(titles(result, CONTEXT_BOOKS));
			if (!missing.isEmpty()) {
				lines.add("- %s, %d books: %s → %s%n".formatted(search.name(), size, result.question().question(),
						String.join(", ", missing)));
			}
		}
		return String.join("", lines);
	}

	private List<String> titles(Result result, int places) {
		return result.found().books().stream().limit(places).map(books::get).map(TestBook::title).toList();
	}

	/** Only what this catalogue contains. */
	private static List<String> right(Question question, int size) {
		List<String> all = new ArrayList<>(question.right());
		all.addAll(question.rightInLarger());
		return EvaluationData.BOOKS.stream().limit(size).map(TestBook::title).filter(all::contains).toList();
	}

	private static String percent(List<Result> results, ToDoubleFunction<Result> share) {
		return results.isEmpty() ? "–"
				: Math.round(100 * results.stream().mapToDouble(share).average().getAsDouble()) + "%";
	}
}
