package com.oldbook.knowledge;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Makes one list out of the results of the different searches. */
final class Ranking {

	/** Usual value of Reciprocal Rank Fusion. It makes the first places a little, but not much more important. */
	private static final double K = 60;

	private Ranking() {
	}

	/**
	 * Adds 1 / (60 + place) for each list that contains it, so no two kinds of points have to be compared. With equal
	 * points, the nearer in meaning comes first, then the newer.
	 *
	 * @param words ids, the best first
	 * @param meaning ids, the nearest first
	 */
	static List<Long> combine(List<Long> words, List<Long> meaning) {
		Map<Long, Double> points = new HashMap<>();
		Map<Long, Integer> places = places(meaning);
		places(words).forEach((id, place) -> points.merge(id, 1 / (K + place), Double::sum));
		places.forEach((id, place) -> points.merge(id, 1 / (K + place), Double::sum));
		return points.keySet().stream()
				.sorted(Comparator.comparingDouble((Long id) -> -points.get(id))
						.thenComparingInt(id -> places.getOrDefault(id, Integer.MAX_VALUE))
						.thenComparing(Comparator.reverseOrder()))
				.toList();
	}

	/** Only the first place of an id counts. */
	private static Map<Long, Integer> places(List<Long> ids) {
		Map<Long, Integer> places = new HashMap<>();
		for (long id : new LinkedHashSet<>(ids)) {
			places.put(id, places.size() + 1);
		}
		return places;
	}

	/**
	 * Exact names come first, titles before authors, but some places always stay for the others.
	 *
	 * @param extremes the cheapest or most expensive books, if the question asks for them
	 * @param combined the result of {@link #combine}
	 */
	static List<Long> choose(List<Long> extremes, Set<Long> titles, Set<Long> authors, List<Long> combined, int limit) {
		Set<Long> chosen = new LinkedHashSet<>();
		add(chosen, extremes, limit * 5 / 12);
		List<Long> names = new ArrayList<>(inOrderOf(combined, titles));
		names.addAll(inOrderOf(combined, authors));
		add(chosen, names, limit * 2 / 3);
		add(chosen, combined, limit);
		// Nobody else needs the places.
		add(chosen, names, limit);
		return chosen.stream().limit(limit).toList();
	}

	private static void add(Set<Long> chosen, Collection<Long> ids, int most) {
		ids.stream().filter(id -> !chosen.contains(id)).limit(most).toList().forEach(chosen::add);
	}

	/** What is not in the list comes last, the newest first. */
	private static List<Long> inOrderOf(List<Long> combined, Set<Long> ids) {
		Set<Long> sorted = new LinkedHashSet<>(combined);
		sorted.retainAll(ids);
		ids.stream().sorted(Comparator.reverseOrder()).forEach(sorted::add);
		return List.copyOf(sorted);
	}
}
