package com.oldbook.demo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.oldbook.common.Text;
import com.oldbook.owner.OwnerAccount;
import com.oldbook.owner.OwnerService;
import com.oldbook.photo.PhotoService;
import com.oldbook.store.StoreMode;
import com.oldbook.store.StoreProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Deletes everything visitors and the owner did in the demo, and puts the sample data back. */
@Service
class DemoReset {

	private final JdbcClient jdbc;
	private final TransactionTemplate transaction;
	private final StoreProperties store;
	private final OwnerService owners;
	private final PhotoService photos;
	private final JsonMapper json;

	DemoReset(JdbcClient jdbc, TransactionTemplate transaction, StoreProperties store, OwnerService owners,
			PhotoService photos, JsonMapper json) {
		this.jdbc = jdbc;
		this.transaction = transaction;
		this.store = store;
		this.owners = owners;
		this.photos = photos;
		this.json = json;
	}

	/** The server may keep running. Visitors wait for a moment and then see the sample data. */
	void reset(OwnerAccount account) throws IOException {
		refuseUnlessDemo();
		// New photos come first, because they take the longest. Until a book uses them, they are ordinary uploads
		// that the clean-up deletes after a day, so nothing is left behind when a later step fails.
		List<SampleBook> books = sampleBooks();
		List<List<UUID>> photoIds = new ArrayList<>();
		for (SampleBook book : books) {
			photoIds.add(uploadPhotos(book));
		}
		replaceEverything(account, books, photoIds);
		photos.deleteUnattachedPhotos();
	}

	private void replaceEverything(OwnerAccount account, List<SampleBook> books, List<List<UUID>> photoIds) {
		for (int attempt = 1;; attempt++) {
			try {
				transaction.executeWithoutResult(status -> {
					deleteEverythingExcept(photoIds.stream().flatMap(List::stream).toList());
					addSampleData(books, photoIds);
					owners.setOwner(account.username(), account.password());
					jdbc.sql("DELETE FROM spring_session").update();
				});
				return;
			}
			catch (ConcurrencyFailureException e) {
				// A request used the same tables in another sequence, and the database stopped one of the two.
				if (attempt == 3) {
					throw e;
				}
			}
		}
	}

	/** Checks both the setting and the database, so a mistake in one of them never deletes a real store. */
	private void refuseUnlessDemo() {
		String installed = jdbc.sql("SELECT mode FROM store_setting").query(String.class).single();
		if (store.mode() != StoreMode.DEMO || !installed.equals(StoreMode.DEMO.name())) {
			throw new IllegalStateException("This is not a demo store. Nothing was changed.");
		}
	}

	private List<SampleBook> sampleBooks() throws IOException {
		try (var file = new ClassPathResource("demo/books.json").getInputStream()) {
			return List.of(json.readValue(file, SampleBook[].class));
		}
	}

	private List<UUID> uploadPhotos(SampleBook book) throws IOException {
		List<UUID> ids = new ArrayList<>();
		for (String name : book.photos()) {
			ids.add(photos.upload(new ClassPathResource("demo/photos/" + name).getContentAsByteArray()).id());
		}
		return ids;
	}

	private void deleteEverythingExcept(List<UUID> newPhotos) {
		// Requests that are being handled finish first, and new ones wait until the sample data is back. Placing an
		// order uses the tables in the same sequence, so those two never block each other.
		jdbc.sql("""
				LOCK TABLE customer, orders, order_item, order_event, attempt, store_setting, book, category, book_photo
				IN ACCESS EXCLUSIVE MODE
				""").update();
		// All other photos become old enough for the clean-up, which also deletes their files.
		jdbc.sql("""
				UPDATE book_photo SET book_id = NULL, position = NULL, created_at = '-infinity'
				WHERE id NOT IN (:new)
				""").param("new", newPhotos).update();
		for (String table : List.of("order_event", "order_item", "orders", "customer", "attempt", "book", "category")) {
			jdbc.sql("DELETE FROM " + table).update();
		}
		// The sample books keep the same numbers, so links and carts from before the reset still work.
		jdbc.sql("ALTER TABLE book ALTER COLUMN id RESTART").update();
		jdbc.sql("ALTER TABLE category ALTER COLUMN id RESTART").update();
	}

	private void addSampleData(List<SampleBook> books, List<List<UUID>> photoIds) {
		jdbc.sql("""
				UPDATE store_setting SET name = DEFAULT, phone = '0900 000 000', email = 'lienhe@example.com',
				    delivery_fee = 30000, bank_name = NULL, bank_account_number = NULL, bank_account_holder = NULL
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
