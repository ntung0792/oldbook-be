package com.oldbook.catalog;

import java.util.List;

import com.oldbook.common.ApiException;
import com.oldbook.common.Text;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/categories")
class CategoryController {

	record CategoryInput(@NotBlank @Size(max = 100) String name) {
	}

	private final CategoryRepository categories;
	private final ApplicationEventPublisher events;

	CategoryController(CategoryRepository categories, ApplicationEventPublisher events) {
		this.categories = categories;
		this.events = events;
	}

	@GetMapping
	List<CategoryWithCount> list() {
		return CategoryWithCount.sorted(categories.findAllWithCount());
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	void add(@Valid @RequestBody CategoryInput input) {
		save(new Category(Text.clean(input.name())));
	}

	@PutMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	void rename(@PathVariable long id, @Valid @RequestBody CategoryInput input) {
		Category category = categories.findById(id).orElseThrow(ApiException::notFound);
		category.setName(Text.clean(input.name()));
		save(category);
		events.publishEvent(new CategoryRenamed(id));
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable long id) {
		try {
			categories.deleteById(id);
		}
		catch (DataIntegrityViolationException e) {
			// The database refuses to delete a category that a book still uses.
			throw new ApiException(HttpStatus.CONFLICT, "CATEGORY_IN_USE");
		}
	}

	private void save(Category category) {
		try {
			categories.saveAndFlush(category);
		}
		catch (DataIntegrityViolationException e) {
			// The database allows each name once, regardless of upper and lower case.
			throw new ApiException(HttpStatus.CONFLICT, "CATEGORY_NAME_TAKEN");
		}
	}
}
