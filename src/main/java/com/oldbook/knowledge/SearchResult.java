package com.oldbook.knowledge;

import java.util.List;

/**
 * @param how whether the search by meaning really happened
 * @param reason why only words were used, null with HYBRID
 * @param books ids of books that can be bought now, the best first. Empty when nothing was found, which is no failure.
 * @param policies parts of the policies, the best first
 */
public record SearchResult(Mode how, Reason reason, List<Long> books, List<String> policies) {

	public enum Mode {
		/** By words and by meaning. */
		HYBRID,
		WORDS_ONLY
	}

	public enum Reason {
		/** No provider in the settings. */
		OFF,
		/** The embedding service answered with an error or not in time. */
		SERVICE,
		/** The database could not compare the vectors. */
		VECTOR_SEARCH,
		/** No text has a vector of the present model yet. */
		NO_VECTORS
	}
}
