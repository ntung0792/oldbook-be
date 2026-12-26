package com.oldbook.catalog;

import java.io.IOException;

import com.oldbook.catalog.BookViews.BookCard;
import com.oldbook.catalog.BookViews.BookDetail;
import com.oldbook.catalog.BookViews.PageOf;
import com.oldbook.photo.CoverStore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/admin/books")
class AdminBookController {

	record StatusInput(@NotNull(message = "Vui lòng chọn trạng thái.") BookStatus status) {
	}

	private final BookService service;
	private final BookSearch search;
	private final CoverStore covers;

	AdminBookController(BookService service, BookSearch search, CoverStore covers) {
		this.service = service;
		this.search = search;
		this.covers = covers;
	}

	@GetMapping
	PageOf<BookCard> list(@RequestParam(required = false) String q, @RequestParam(required = false) BookStatus status,
			@RequestParam(defaultValue = "1") int page) {
		return search.all(q, status, page);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	BookDetail create(@Valid @RequestBody BookInput input) {
		return service.create(input);
	}

	@GetMapping("/{id}")
	BookDetail get(@PathVariable long id) {
		return service.get(id);
	}

	@PutMapping("/{id}")
	BookDetail update(@PathVariable long id, @Valid @RequestBody BookInput input) {
		return service.update(id, input);
	}

	@PutMapping("/{id}/status")
	BookDetail changeStatus(@PathVariable long id, @Valid @RequestBody StatusInput input) {
		return service.changeStatus(id, input.status());
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable long id) {
		service.delete(id);
	}

	@PutMapping("/{id}/cover")
	BookDetail setCover(@PathVariable long id, @RequestParam MultipartFile file) throws IOException {
		service.get(id);
		String stored = covers.store(file.getBytes());
		try {
			return service.setCover(id, stored);
		}
		catch (RuntimeException ex) {
			covers.delete(stored);
			throw ex;
		}
	}

	@DeleteMapping("/{id}/cover")
	BookDetail removeCover(@PathVariable long id) {
		return service.setCover(id, null);
	}
}
