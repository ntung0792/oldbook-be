package com.oldbook.sample;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.oldbook.common.Text;
import com.oldbook.photo.PhotoService;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Books and settings for development and tests. It only fills a new store and never changes one that is in use. */
@Service
class SampleData {

	private final JdbcClient jdbc;
	private final TransactionTemplate transaction;
	private final PhotoService photos;
	private final JsonMapper json;

	SampleData(JdbcClient jdbc, TransactionTemplate transaction, PhotoService photos, JsonMapper json) {
		this.jdbc = jdbc;
		this.transaction = transaction;
		this.photos = photos;
		this.json = json;
	}

	void add() throws IOException {
		refuseUnlessNew();
		// Until a book uses them, photos are ordinary uploads that the clean-up deletes after a day, so nothing is left
		// behind when a later step fails.
		List<SampleBook> books = sampleBooks();
		List<List<UUID>> photoIds = new ArrayList<>();
		for (SampleBook book : books) {
			photoIds.add(uploadPhotos(book));
		}
		transaction.executeWithoutResult(status -> {
			refuseUnlessNew();
			addSampleData(books, photoIds);
		});
	}

	/** The owner of a real store fills in the settings first, so a store with settings is never touched either. */
	private void refuseUnlessNew() {
		boolean used = jdbc.sql("""
				SELECT phone IS NOT NULL OR delivery_fee IS NOT NULL OR EXISTS (SELECT FROM book)
				    OR EXISTS (SELECT FROM category) OR EXISTS (SELECT FROM orders) OR EXISTS (SELECT FROM customer)
				FROM store_setting FOR UPDATE
				""").query(Boolean.class).single();
		if (used) {
			throw new IllegalStateException("This store is already in use. Sample data is only for a new, empty store. "
					+ "Nothing was changed.");
		}
	}

	private List<SampleBook> sampleBooks() throws IOException {
		try (var file = new ClassPathResource("sample/books.json").getInputStream()) {
			return List.of(json.readValue(file, SampleBook[].class));
		}
	}

	private List<UUID> uploadPhotos(SampleBook book) throws IOException {
		List<UUID> ids = new ArrayList<>();
		for (String name : book.photos()) {
			ids.add(photos.upload(new ClassPathResource("sample/photos/" + name).getContentAsByteArray()).id());
		}
		return ids;
	}

	private void addSampleData(List<SampleBook> books, List<List<UUID>> photoIds) {
		// Nobody can receive money through this account.
		jdbc.sql("""
				UPDATE store_setting SET address = '12 Đường Mẫu, Phường Mẫu, Hà Nội', phone = '0900 000 000',
				    email = 'lienhe@example.com', delivery_fee = 30000,
				    bank_name = 'Ngân hàng A', bank_account_number = '0000 0000 0000',
				    bank_account_holder = 'NGUYEN VAN A'
				""").update();
		Map<String, Long> categories = new HashMap<>();
		// The list shows the newest book first, so the first sample book is added last.
		for (int i = books.size() - 1; i >= 0; i--) {
			SampleBook book = books.get(i);
			long category = categories.computeIfAbsent(book.category(), this::addCategory);
			photos.attach(addBook(book, category), photoIds.get(i));
		}
	}

	private long addCategory(String name) {
		return jdbc.sql("INSERT INTO category (name) VALUES (:name) RETURNING id")
				.param("name", name)
				.query(Long.class)
				.single();
	}

	private long addBook(SampleBook book, long category) {
		return jdbc.sql("""
				INSERT INTO book (title, author, category_id, condition, condition_notes, price, quantity, visible,
				    publisher, published_year, description, search_text)
				VALUES (:title, :author, :category, :condition, :notes, :price, :quantity, :visible,
				    :publisher, :year, :description, :search) RETURNING id
				""")
				.param("title", book.title())
				.param("author", book.author())
				.param("category", category)
				.param("condition", book.condition())
				.param("notes", book.conditionNotes())
				.param("price", book.price())
				.param("quantity", book.quantity())
				.param("visible", book.visible())
				.param("publisher", book.publisher())
				.param("year", book.publishedYear())
				.param("description", book.description())
				.param("search", Text.forSearch(book.title() + " " + book.author()))
				.query(Long.class)
				.single();
	}
}
