package com.oldbook.chat;

import static com.oldbook.chat.EvaluationData.BOOKS;
import static com.oldbook.chat.EvaluationData.MARKS;
import static com.oldbook.chat.EvaluationData.POLICIES;
import static com.oldbook.chat.EvaluationData.QUESTIONS;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.oldbook.chat.EvaluationData.Kind;
import com.oldbook.chat.EvaluationData.Mark;
import com.oldbook.chat.EvaluationData.Question;
import com.oldbook.chat.EvaluationData.TestBook;
import com.oldbook.common.Text;
import org.junit.jupiter.api.Test;

/** Mistakes in the test data would make every measurement wrong. */
class EvaluationDataTest {

	@Test
	void hasEachWorkOnlyOnce() {
		assertThat(BOOKS).hasSize(EvaluationData.SIZES.getLast());
		assertThat(BOOKS.stream().map(book -> Text.words(book.name()))).doesNotHaveDuplicates();
		assertThat(BOOKS.stream().map(EvaluationData::id)).doesNotHaveDuplicates();
	}

	@Test
	void onlyHasBooksThatTheOwnerCouldSave() {
		assertThat(BOOKS).allSatisfy(book -> {
			assertThat(book.title()).isNotBlank().hasSizeLessThanOrEqualTo(200);
			assertThat(book.author()).isNotBlank().hasSizeLessThanOrEqualTo(200);
			assertThat(book.price()).isBetween(1_000, 100_000_000);
			assertThat(book.description()).isNotBlank();
		});
	}

	@Test
	void hasEnoughQuestionsOfEachKind() {
		assertThat(QUESTIONS.stream().map(Question::id)).doesNotHaveDuplicates();
		assertThat(Arrays.stream(Kind.values())).allSatisfy(kind -> assertThat(QUESTIONS)
				.filteredOn(question -> question.kind() == kind && question.isFor(34)).hasSizeGreaterThanOrEqualTo(5));
	}

	/** Titles must be clear, and a right book must be for sale in the smallest catalogue that is asked for it. */
	@Test
	void hasPossibleRightResults() {
		assertThat(QUESTIONS).allSatisfy(question -> {
			List<String> all = Stream.of(question.right(), question.rightInLarger(), question.shown())
					.flatMap(List::stream).toList();
			assertThat(all).allSatisfy(title -> assertThat(BOOKS).filteredOn(book -> book.title().equals(title))
					.singleElement().matches(TestBook::isForSale));
			if (!question.onlyLarger()) {
				assertThat(titles(EvaluationData.SMALL)).containsAll(question.right()).containsAll(question.shown());
				assertThat(question.rightInLarger()).doesNotContainAnyElementsOf(titles(EvaluationData.SMALL));
			}
			switch (question.kind()) {
				case POLICY -> assertThat(POLICIES).containsOnlyOnce(question.policy());
				case NOTHING, TOPIC -> assertThat(question.right()).isEmpty();
				default -> assertThat(question.right()).isNotEmpty();
			}
		});
	}

	@Test
	void hasOneMarkForEachBookAndTopic() {
		assertThat(MARKS.stream().map(mark -> mark.question() + mark.book())).doesNotHaveDuplicates();
		assertThat(MARKS.stream().map(Mark::question))
				.isSubsetOf(QUESTIONS.stream().filter(q -> q.kind() == Kind.TOPIC).map(Question::id).toList());
		assertThat(MARKS.stream().map(Mark::book)).isSubsetOf(BOOKS.stream().map(TestBook::name).toList());
	}

	private static List<String> titles(int size) {
		return IntStream.range(0, size).mapToObj(i -> BOOKS.get(i).title()).collect(Collectors.toList());
	}
}
