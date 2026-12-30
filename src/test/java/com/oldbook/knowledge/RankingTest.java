package com.oldbook.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;

class RankingTest {

	private static final List<Long> MANY = LongStream.rangeClosed(101, 120).boxed().toList();

	@Test
	void prefersWhatBothListsContain() {
		// 7 has 1/63 + 1/61 = 0.03227, 2 has 1/62 + 1/62 = 0.03226, and 1 has 1/61 = 0.0164.
		assertThat(Ranking.combine(List.of(1L, 2L, 7L), List.of(7L, 2L))).containsExactly(7L, 2L, 1L);
	}

	@Test
	void prefersTheLastOfBothListsToTheFirstOfOne() {
		// 9 has 1/80 + 1/80 = 0.025, and 1 has 1/61 = 0.0164.
		assertThat(Ranking.combine(concat(List.of(1L), LongStream.rangeClosed(200, 217).boxed().toList(), List.of(9L)),
				concat(LongStream.rangeClosed(300, 318).boxed().toList(), List.of(9L)))).startsWith(9L);
	}

	@Test
	void withEqualPointsTheNearerThenTheNewerIsFirst() {
		// 1 and 2 have the same two places in turn. 2 is nearer in meaning.
		assertThat(Ranking.combine(List.of(1L, 2L), List.of(2L, 1L))).containsExactly(2L, 1L);
		// The same place in one list each.
		assertThat(Ranking.combine(List.of(9L), List.of(3L))).containsExactly(3L, 9L);
		assertThat(Ranking.choose(List.of(), Set.of(4L, 6L, 5L), Set.of(), List.of(), 12)).containsExactly(6L, 5L, 4L);
	}

	@Test
	void countsABookOncePerListWithItsBestPlace() {
		// 6 has the second place and 1/62. With the third place and 1/63, it would come after 8.
		assertThat(Ranking.combine(List.of(5L, 5L, 6L), List.of(7L, 9L, 8L))).containsExactly(7L, 5L, 9L, 6L, 8L);
		assertThat(Ranking.combine(List.of(5L, 5L), List.of(5L))).containsExactly(5L);
	}

	@Test
	void worksWithOneOrNoList() {
		assertThat(Ranking.combine(List.of(3L, 1L, 2L), List.of())).containsExactly(3L, 1L, 2L);
		assertThat(Ranking.combine(List.of(), List.of(3L, 1L, 2L))).containsExactly(3L, 1L, 2L);
		assertThat(Ranking.combine(List.of(), List.of())).isEmpty();
		assertThat(Ranking.choose(List.of(), Set.of(), Set.of(), List.of(), 12)).isEmpty();
	}

	@Test
	void putsTitlesBeforeAuthorsBeforeOthers() {
		assertThat(Ranking.choose(List.of(), Set.of(1L), Set.of(2L, 3L), List.of(8L, 3L, 9L, 2L), 12))
				.containsExactly(1L, 3L, 2L, 8L, 9L);
	}

	@Test
	void keepsPlacesForOthersWhenManyNamesFit() {
		List<Long> chosen = Ranking.choose(List.of(), Set.of(),
				Set.copyOf(LongStream.rangeClosed(1, 30).boxed().toList()), MANY, 12);
		assertThat(chosen).hasSize(12);
		assertThat(chosen.subList(0, 8)).containsExactly(30L, 29L, 28L, 27L, 26L, 25L, 24L, 23L);
		assertThat(chosen.subList(8, 12)).containsExactly(101L, 102L, 103L, 104L);
	}

	@Test
	void givesFreePlacesToMoreNames() {
		assertThat(Ranking.choose(List.of(), Set.of(), Set.copyOf(LongStream.rangeClosed(1, 30).boxed().toList()),
				List.of(101L), 12)).hasSize(12).contains(101L);
	}

	@Test
	void putsAtMostFiveCheapestBooksFirst() {
		List<Long> chosen = Ranking.choose(List.of(1L, 2L, 3L, 4L, 5L, 6L), Set.of(2L), Set.of(), MANY, 12);
		assertThat(chosen).hasSize(12).doesNotHaveDuplicates().startsWith(1L, 2L, 3L, 4L, 5L, 101L);
	}

	@SafeVarargs
	private static List<Long> concat(List<Long>... lists) {
		return java.util.stream.Stream.of(lists).flatMap(List::stream).toList();
	}
}
