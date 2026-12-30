package com.oldbook.knowledge;

import java.util.List;

/**
 * What the documents of a book are made of. Price, quantity, visibility and condition are missing on purpose: they change
 * often and are always read from the book itself.
 *
 * @param publisher can be missing
 * @param publishedYear can be missing
 * @param description can be missing
 */
record BookText(long id, String title, String author, String category, String publisher, Integer publishedYear,
		String description) {

	private static final int LONGEST_DESCRIPTION = 1_500;

	/** One document, or several with the same beginning when the description is long. */
	List<Passage> passages() {
		if (description == null || description.isBlank()) {
			return List.of(passage(""));
		}
		return Splitter.split(description, LONGEST_DESCRIPTION).stream().map(this::passage).toList();
	}

	private Passage passage(String text) {
		StringBuilder content = new StringBuilder(title).append("\nTác giả: ").append(author)
				.append("\nDanh mục: ").append(category);
		// The labels are not among the words, because then every book would fit a question with "tác giả".
		StringBuilder other = new StringBuilder(category);
		if (publisher != null) {
			content.append("\nNhà xuất bản: ").append(publisher);
			other.append('\n').append(publisher);
		}
		if (publishedYear != null) {
			content.append("\nNăm xuất bản: ").append(publishedYear);
			other.append('\n').append(publishedYear);
		}
		if (!text.isEmpty()) {
			content.append('\n').append(text);
			other.append('\n').append(text);
		}
		return new Passage(content.toString(), title + "\n" + author, other.toString());
	}
}
