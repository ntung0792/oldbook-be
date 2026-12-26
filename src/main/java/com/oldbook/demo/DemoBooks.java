package com.oldbook.demo;

import java.io.IOException;
import java.util.List;

import com.oldbook.catalog.BookInput;
import com.oldbook.catalog.BookService;
import com.oldbook.catalog.BookStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Sample books for the portfolio demo. The web app labels them on every page. */
@Component
@ConditionalOnProperty("demo.books")
public class DemoBooks implements ApplicationRunner {

	record Sample(String title, String author, Long categoryId, Long priceVnd, String description, BookStatus status) {
	}

	private static final Logger log = LoggerFactory.getLogger(DemoBooks.class);

	private final BookService books;
	private final JdbcTemplate jdbc;
	private final JsonMapper json;

	DemoBooks(BookService books, JdbcTemplate jdbc, JsonMapper json) {
		this.books = books;
		this.jdbc = jdbc;
		this.json = json;
	}

	@Override
	@Transactional
	public void run(ApplicationArguments arguments) throws IOException {
		if (Boolean.TRUE.equals(jdbc.queryForObject("select is_called from book_id_seq", Boolean.class))) {
			return; // the catalogue has been used before, even if it is empty now
		}
		List<Sample> samples;
		try (var file = new ClassPathResource("demo/books.json").getInputStream()) {
			samples = json.readValue(file, new TypeReference<>() {
			});
		}
		for (Sample sample : samples) {
			var book = books.create(new BookInput(sample.title(), sample.author(), sample.priceVnd(), sample.categoryId(),
					sample.description(), null, null, "Tiếng Việt", null, null));
			if (sample.status() != BookStatus.DRAFT) {
				books.changeStatus(book.id(), sample.status());
			}
		}
		log.info("Added {} sample books", samples.size());
	}
}
