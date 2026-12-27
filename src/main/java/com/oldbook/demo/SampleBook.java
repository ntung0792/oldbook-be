package com.oldbook.demo;

import java.util.List;

/** A book in demo/books.json. The photos are file names in demo/photos, and the first is the cover. */
record SampleBook(String title, String author, String category, String condition, String conditionNotes, int price,
		int quantity, boolean visible, String publisher, Integer publishedYear, String description,
		List<String> photos) {
}
