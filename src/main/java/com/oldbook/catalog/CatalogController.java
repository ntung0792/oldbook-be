package com.oldbook.catalog;

import java.util.List;

import com.oldbook.catalog.BookViews.BookCard;
import com.oldbook.catalog.BookViews.BookDetail;
import com.oldbook.catalog.BookViews.CategoryView;
import com.oldbook.catalog.BookViews.PageOf;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What readers can see. */
@RestController
@RequestMapping("/api")
class CatalogController {

	private final BookSearch search;
	private final CategoryRepository categories;

	CatalogController(BookSearch search, CategoryRepository categories) {
		this.search = search;
		this.categories = categories;
	}

	@GetMapping("/categories")
	List<CategoryView> categories() {
		return categories.findAllByOrderByPosition().stream().map(CategoryView::of).toList();
	}

	@GetMapping("/books")
	PageOf<BookCard> books(@RequestParam(required = false) String q, @RequestParam(required = false) String category,
			@RequestParam(required = false) String sort, @RequestParam(defaultValue = "1") int page) {
		return search.available(q, category, sort, page);
	}

	@GetMapping("/books/{id}")
	BookDetail book(@PathVariable long id) {
		return search.publicBook(id);
	}
}
