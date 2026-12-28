package com.oldbook.sample;

import java.util.List;

/** A book in sample/books.json. The photos are file names in sample/photos, and the first is the cover. */
record SampleBook(String title, String author, String category, String condition, String conditionNotes, int price,
		int quantity, boolean visible, String publisher, Integer publishedYear, String description,
		List<String> photos) {
}
