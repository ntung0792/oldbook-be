package com.oldbook.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import com.oldbook.catalog.BookCondition;
import com.oldbook.catalog.BookForSale;
import com.oldbook.chat.EvaluationData.Question;
import com.oldbook.chat.EvaluationData.TestBook;

/** The search of the chatbot until Sprint 10: common words, and always the complete policies. */
final class TodaysSearch implements EvaluatedSearch {

	/** With few books, the chooser takes all without comparing them. These add no result, but make it compare. */
	private static final List<BookForSale> FILLERS = LongStream.rangeClosed(1, BookChooser.MOST)
			.mapToObj(i -> new BookForSale(-i, "", "", "", BookCondition.GOOD, null, 0, 1, null, null, null)).toList();

	private final int limit;
	private List<BookForSale> books;
	private Map<String, Long> ids;

	TodaysSearch(int limit) {
		this.limit = limit;
	}

	@Override
	public String name() {
		return "Today, " + limit + " books";
	}

	@Override
	public void prepare(int size) {
		books = EvaluationData.forSale(size);
		ids = EvaluationData.BOOKS.stream().limit(size).filter(TestBook::isForSale)
				.collect(Collectors.toMap(TestBook::title, EvaluationData::id, (first, second) -> first));
	}

	@Override
	public Found find(Question question) {
		Set<Long> shown = question.shown().stream().map(ids::get).collect(Collectors.toSet());
		List<BookForSale> all = new ArrayList<>(books);
		all.addAll(FILLERS);
		List<BookForSale> found = BookChooser.choose(all, shown,
				Stream.of(question.question(), question.earlier()).filter(text -> text != null).toList())
				.stream().filter(book -> book.id() > 0).limit(limit).toList();
		return new Found(found.stream().map(BookForSale::id).toList(), List.of(EvaluationData.POLICIES));
	}
}
