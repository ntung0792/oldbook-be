package com.oldbook.catalog;

import java.text.Collator;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import jakarta.validation.constraints.NotNull;

record CategoryWithCount(@NotNull Long id, @NotNull String name, @NotNull Long bookCount) {

	/** In Vietnamese alphabetical order, where Đ comes right after D. */
	static List<CategoryWithCount> sorted(List<CategoryWithCount> categories) {
		Collator vietnamese = Collator.getInstance(Locale.of("vi"));
		return categories.stream().sorted(Comparator.comparing(CategoryWithCount::name, vietnamese)).toList();
	}
}
