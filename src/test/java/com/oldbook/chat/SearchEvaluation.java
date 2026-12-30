package com.oldbook.chat;

import static com.oldbook.chat.EvaluationData.QUESTIONS;
import static com.oldbook.chat.EvaluationData.SIZES;
import static com.oldbook.chat.EvaluationData.SMALL;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.oldbook.chat.EvaluatedSearch.Found;
import com.oldbook.chat.EvaluationData.Kind;
import com.oldbook.chat.EvaluationData.Mark;
import com.oldbook.chat.EvaluationData.Question;
import com.oldbook.chat.EvaluationData.TestBook;
import org.junit.jupiter.api.Test;

/**
 * Measures how good a search is. Its name does not end with "Test", so it only runs when it is asked for:
 *
 * <pre>./mvnw test -Dtest=SearchEvaluation</pre>
 *
 * The tables are printed and saved in target/search-evaluation.md.
 */
class SearchEvaluation {

	private static final int CONTEXT_BOOKS = 12;
	private static final int FIRST = 5;
	private static final int POLICY_PARTS = 3;

	private record Result(Question question, Found found) {
	}

	private final Map<Long, TestBook> books = EvaluationData.BOOKS.stream()
			.collect(Collectors.toMap(EvaluationData::id, book -> book));
	private final Map<String, Boolean> marks = EvaluationData.MARKS.stream()
			.collect(Collectors.toMap(mark -> mark.question() + mark.book(), Mark::fits));
	private final TreeSet<String> unmarked = new TreeSet<>();

	@Test
	void measure() throws IOException {
		List<EvaluatedSearch> searches = List.of(new TodaysSearch(CONTEXT_BOOKS), new TodaysSearch(BookChooser.MOST));
		StringBuilder text = new StringBuilder("## A. Quality with the ").append(SMALL).append(" sample books\n\n");
		text.append(table(searches, List.of(SMALL)));
		text.append("\n## B. Behavior with more books. A hint only, says nothing about quality in the real store\n\n");
		text.append(table(searches, SIZES.subList(1, SIZES.size())));
		text.append("\n## Right books that are not among the first ").append(CONTEXT_BOOKS).append("\n\n");
		for (int size : SIZES) {
			text.append(missing(searches.getFirst(), size));
		}
		Files.writeString(Path.of("target/search-evaluation.md"), text);
		// Without the name of the search, so the marks are not influenced by it.
		Files.write(Path.of("target/search-evaluation-unmarked.txt"), unmarked);
		System.out.println(text);
		System.out.println(unmarked.size() + " results of topics have no mark yet.");
	}

	private String table(List<EvaluatedSearch> searches, List<Integer> sizes) {
		List<Kind> kinds = List.of(Kind.EXACT, Kind.NO_ACCENTS, Kind.MEANING, Kind.PRICE, Kind.EXTREME, Kind.FOLLOW_UP);
		StringBuilder text = new StringBuilder("Recall@").append(CONTEXT_BOOKS).append(" (Recall@").append(FIRST)
				.append(")\n\n| Search | Books |");
		kinds.forEach(kind -> text.append(" ").append(kind).append(" |"));
		text.append(" Policies, Recall@3 | Topics, Precision@5 | MRR of names | Not for sale | Context, middle and largest")
				.append(" |\n").append("|---".repeat(kinds.size() + 7)).append("|\n");
		for (int size : sizes) {
			for (EvaluatedSearch search : searches) {
				List<Result> results = run(search, size);
				text.append("| ").append(search.name()).append(" | ").append(size).append(" |");
				for (Kind kind : kinds) {
					List<Result> some = of(results, kind);
					text.append(" ").append(percent(some, result -> recall(result, size, CONTEXT_BOOKS))).append(" (")
							.append(percent(some, result -> recall(result, size, FIRST))).append(") |");
				}
				text.append(" ").append(percent(of(results, Kind.POLICY), SearchEvaluation::policyRecall)).append(" | ")
						.append(precision(of(results, Kind.TOPIC), size)).append(" | ").append(names(results, size))
						.append(" | ").append(notForSale(results)).append(" | ").append(context(results))
						.append(" |\n");
			}
		}
		return text.toString();
	}

	private static List<Result> run(EvaluatedSearch search, int size) {
		search.prepare(size);
		return QUESTIONS.stream().filter(question -> question.isFor(size))
				.map(question -> new Result(question, search.find(question))).toList();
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

	private static String context(List<Result> results) {
		List<Integer> sizes = results.stream().map(result -> result.found().context().length()).sorted().toList();
		return String.format(Locale.ROOT, "%,d and %,d characters", sizes.get(sizes.size() / 2), sizes.getLast());
	}

	private String missing(EvaluatedSearch search, int size) {
		List<String> lines = new ArrayList<>();
		for (Result result : run(search, size)) {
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
