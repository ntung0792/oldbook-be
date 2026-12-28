package com.oldbook.catalog;

import org.springframework.data.domain.Sort;

/** The order of the books that customers see. */
public enum BookSort {
	NEWEST(Sort.unsorted()),
	TITLE_ASC(Sort.by("title").ascending()),
	TITLE_DESC(Sort.by("title").descending()),
	PRICE_ASC(Sort.by("price").ascending()),
	PRICE_DESC(Sort.by("price").descending()),
	CONDITION(Sort.by("conditionRank"));

	private final Sort sort;

	/** Equal books are listed newest first. Without a fixed order, a book could appear on two pages. */
	BookSort(Sort sort) {
		this.sort = sort.and(Sort.by("id").descending());
	}

	Sort sort() {
		return sort;
	}
}
