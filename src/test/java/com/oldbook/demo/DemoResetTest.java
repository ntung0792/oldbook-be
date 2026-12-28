package com.oldbook.demo;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import com.jayway.jsonpath.JsonPath;
import com.oldbook.IntegrationTest;
import com.oldbook.owner.OwnerAccount;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class DemoResetTest {

	static final OwnerAccount OWNER = new OwnerAccount("demo-owner", "the demo password");

	@Nested
	@IntegrationTest
	@TestPropertySource(properties = "PHOTO_DIR=target/test-photos-demo")
	class InDemoMode extends Shared {

		@BeforeEach
		void installAsDemo() {
			jdbc.sql("UPDATE store_setting SET mode = 'DEMO'").update();
		}

		@Test
		void addsVariedSampleBooks() throws Exception {
			demo.reset(OWNER);

			assertThat(number("SELECT count(*) FROM book")).isGreaterThanOrEqualTo(30);
			assertThat(number("SELECT count(DISTINCT condition) FROM book")).isEqualTo(4);
			assertThat(number("SELECT count(*) FROM category")).isGreaterThanOrEqualTo(5);
			assertThat(number("SELECT count(*) FROM book WHERE visible AND quantity = 0")).isPositive();
			assertThat(number("SELECT count(*) FROM book WHERE NOT visible")).isPositive();
			mvc.perform(get("/api/books")).andExpect(status().isOk())
					.andExpect(jsonPath("$.books[0].title").value("Nhà giả kim"));
			mvc.perform(get("/api/books").param("q", "nguyen nhat anh"))
					.andExpect(jsonPath("$.books.length()").value(3));
			mvc.perform(get("/api/store")).andExpect(jsonPath("$.checkoutOpen").value(true))
					.andExpect(jsonPath("$.phone").value("0900 000 000"));
			assertTheOwnerCouldSaveEveryBook();
		}

		private void assertTheOwnerCouldSaveEveryBook() throws Exception {
			for (long id : jdbc.sql("SELECT id FROM book").query(Long.class).list()) {
				Map<String, Object> book = JsonPath.read(content(mvc.perform(
						get("/api/admin/books/{id}", id).with(user("owner").roles("OWNER")))), "$");
				List<Map<String, Object>> photos = JsonPath.read(book, "$.photos");
				book.put("photoIds", photos.stream().map(photo -> photo.get("id")).toList());
				book.put("loadedQuantity", book.get("quantity"));
				mvc.perform(put("/api/admin/books/{id}", id).with(user("owner").roles("OWNER")).with(csrf())
						.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(book)))
						.andExpect(status().is2xxSuccessful());
			}
		}

		@Test
		void removesEverythingThatWasDoneInTheDemo() throws Exception {
			demo.reset(new OwnerAccount("someone", "another password"));
			long book = jdbc.sql("SELECT id FROM book WHERE title = 'Hoàng tử bé'").query(Long.class).single();
			String sampleBooks = snapshot("book");
			String settings = snapshot("store_setting");
			List<Path> oldFiles = files();
			assertThat(oldFiles).isNotEmpty().allMatch(Files::exists);

			order(book).andExpect(status().is2xxSuccessful());
			upload();
			assertThat(number("SELECT count(*) FROM book_photo WHERE book_id IS NULL")).isEqualTo(1);
			oldFiles.addAll(files());
			jdbc.sql("UPDATE book SET title = 'Changed', visible = false WHERE id <> :id").param("id", book).update();
			jdbc.sql("INSERT INTO category (name) VALUES ('Added')").update();
			jdbc.sql("UPDATE store_setting SET name = 'Changed', phone = NULL, delivery_fee = NULL").update();
			Cookie session = signIn("someone", "another password").andExpect(status().isOk())
					.andReturn().getResponse().getCookie("owner-access");
			mvc.perform(get("/api/admin/session").cookie(session)).andExpect(status().isOk());
			Cookie customer = register().andExpect(status().isCreated())
					.andReturn().getResponse().getCookie("customer-access");
			jdbc.sql("UPDATE orders SET customer_id = (SELECT id FROM customer)").update();

			resetWhileARequestUsesTheTablesInAnotherSequence();

			for (String table : List.of("orders", "order_item", "order_event", "attempt", "customer")) {
				assertThat(number("SELECT count(*) FROM " + table)).as(table).isZero();
			}
			// The numbers of the books are the same too.
			assertThat(snapshot("book")).isEqualTo(sampleBooks);
			assertThat(snapshot("store_setting")).isEqualTo(settings);
			assertThat(number("SELECT count(*) FROM category WHERE name = 'Added'")).isZero();
			assertThat(number("SELECT count(*) FROM book_photo WHERE book_id IS NULL")).isZero();
			assertThat(files()).isNotEmpty().allMatch(Files::exists);
			assertThat(oldFiles).noneMatch(Files::exists);

			mvc.perform(get("/api/admin/session").cookie(session)).andExpect(status().isUnauthorized());
			mvc.perform(get("/api/customer/account").cookie(customer)).andExpect(status().isUnauthorized());
			assertThat(number("SELECT count(*) FROM login WHERE customer_id IS NOT NULL OR ended_at IS NULL")).isZero();
			signIn("someone", "another password").andExpect(status().isUnauthorized());
			signIn(OWNER.username(), OWNER.password()).andExpect(status().isOk());
		}

		private void resetWhileARequestUsesTheTablesInAnotherSequence() throws Exception {
			var tableIsUsed = new CountDownLatch(1);
			try (var request = Executors.newSingleThreadExecutor()) {
				var finished = request.submit(() -> transaction.executeWithoutResult(status -> {
					number("SELECT count(*) FROM category");
					tableIsUsed.countDown();
					await().atMost(Duration.ofMinutes(2)).until(() -> number("""
							SELECT count(*) FROM pg_locks WHERE NOT granted AND relation = 'category'::regclass
							""") == 1);
					number("SELECT count(*) FROM book");
				}));
				tableIsUsed.await();
				demo.reset(OWNER);
				finished.get();
			}
		}

		@Test
		void changesNothingWhenAStepFails() {
			addBook();
			String before = snapshot();

			assertThatThrownBy(() -> demo.reset(new OwnerAccount("demo-owner", "short")));

			assertThat(snapshot()).isEqualTo(before);
		}

		@Test
		void refusesADatabaseThatBelongsToARealStore() {
			jdbc.sql("UPDATE store_setting SET mode = 'REAL'").update();
			assertRefusedWithoutChanges();
		}
	}

	@Nested
	@IntegrationTest
	@TestPropertySource(properties = { "STORE_MODE=real", "PHOTO_DIR=target/test-photos-real" })
	class InRealMode extends Shared {

		@Test
		void refusesToRun() {
			assertRefusedWithoutChanges();
		}

		@Test
		void refusesADatabaseThatBelongsToADemo() {
			jdbc.sql("UPDATE store_setting SET mode = 'DEMO'").update();
			assertRefusedWithoutChanges();
			jdbc.sql("UPDATE store_setting SET mode = 'REAL'").update();
		}
	}

	abstract static class Shared {

		@Autowired
		DemoReset demo;

		@Autowired
		JdbcClient jdbc;

		@Autowired
		TransactionTemplate transaction;

		@Autowired
		MockMvc mvc;

		@Autowired
		JsonMapper json;

		@Value("${PHOTO_DIR}")
		Path photoDirectory;

		void addBook() {
			jdbc.sql("""
					WITH new_category AS (INSERT INTO category (name) VALUES (:name) RETURNING id)
					INSERT INTO book (title, author, category_id, condition, price, quantity, visible, search_text)
					SELECT 'Kept', 'Author', id, 'GOOD', 50000, 1, true, 'kept' FROM new_category
					""").param("name", UUID.randomUUID().toString()).update();
		}

		void assertRefusedWithoutChanges() {
			addBook();
			String before = snapshot();

			assertThatThrownBy(() -> demo.reset(OWNER)).hasMessageContaining("not a demo store");

			assertThat(snapshot()).isEqualTo(before);
			assertThat(before).contains("Kept");
		}

		/** Everything the store keeps, except uploads that no book uses. */
		String snapshot() {
			return List.of("book", "category", "orders", "order_item", "order_event", "store_setting", "owner",
					"customer", "login").stream().map(this::snapshot).collect(Collectors.joining("\n"))
					+ jdbc.sql("SELECT count(*) FROM book_photo WHERE book_id IS NOT NULL").query(String.class).single();
		}

		String snapshot(String table) {
			return jdbc.sql("SELECT coalesce(string_agg(t::text, ';' ORDER BY t::text), '') FROM " + table + " t")
					.query(String.class).single();
		}

		int number(String sql) {
			return jdbc.sql(sql).query(Integer.class).single();
		}

		/** The files of all photos in the database. */
		List<Path> files() {
			List<Path> files = new ArrayList<>();
			for (String id : jdbc.sql("SELECT id FROM book_photo").query(String.class).list()) {
				files.add(photoDirectory.resolve(id + "-480.jpg"));
				files.add(photoDirectory.resolve(id + "-1600.jpg"));
			}
			return files;
		}

		ResultActions order(long book) throws Exception {
			int price = jdbc.sql("SELECT price FROM book WHERE id = :id").param("id", book).query(Integer.class)
					.single();
			return mvc.perform(post("/api/orders").with(csrf()).contentType(MediaType.APPLICATION_JSON).content("""
					{"idempotencyKey":"%s","items":[{"bookId":%d,"quantity":1,"price":%d}],"deliveryFee":30000,
					 "recipientName":"Nguyễn Thị Mẫu","phone":"0900000123","province":"Thành phố Hồ Chí Minh",
					 "ward":"Phường Bến Thành","street":"12 Đường Mẫu","paymentMethod":"CASH_ON_DELIVERY"}"""
					.formatted(UUID.randomUUID(), book, price)));
		}

		void upload() throws Exception {
			byte[] photo = new ClassPathResource("photos/red-blue.webp").getContentAsByteArray();
			mvc.perform(multipart("/api/admin/photos").file(new MockMultipartFile("file", photo))
					.with(user("owner").roles("OWNER")).with(csrf())).andExpect(status().is2xxSuccessful());
		}

		ResultActions register() throws Exception {
			return mvc.perform(post("/api/customer/account").with(csrf()).contentType(MediaType.APPLICATION_JSON)
					.content("{\"name\":\"Mẫu\",\"phone\":\"0900000123\",\"password\":\"a long password\"}"));
		}

		ResultActions signIn(String username, String password) throws Exception {
			return mvc.perform(post("/api/admin/session").with(csrf()).contentType(MediaType.APPLICATION_JSON)
					.content("{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, password)));
		}

		static String content(ResultActions result) throws Exception {
			return result.andReturn().getResponse().getContentAsString();
		}
	}
}
