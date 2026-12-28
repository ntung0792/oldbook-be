package com.oldbook.sample;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.jayway.jsonpath.JsonPath;
import com.oldbook.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@TestPropertySource(properties = "PHOTO_DIR=target/test-photos-sample")
class SampleDataTest {

	@Autowired
	SampleData sampleData;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	MockMvc mvc;

	@Autowired
	JsonMapper json;

	@Value("${PHOTO_DIR}")
	Path photoDirectory;

	@BeforeEach
	@AfterEach
	void emptyTheStore() {
		for (String table : List.of("order_event", "order_item", "orders", "customer", "book_photo", "book",
				"category")) {
			jdbc.sql("DELETE FROM " + table).update();
		}
		jdbc.sql("""
				UPDATE store_setting SET name = DEFAULT, phone = NULL, email = NULL, delivery_fee = NULL,
				    bank_name = NULL, bank_account_number = NULL, bank_account_holder = NULL
				""").update();
	}

	@Test
	void fillsANewStoreWithVariedBooks() throws Exception {
		sampleData.add();

		assertThat(number("SELECT count(*) FROM book")).isGreaterThanOrEqualTo(30);
		assertThat(number("SELECT count(DISTINCT condition) FROM book")).isEqualTo(4);
		assertThat(number("SELECT count(*) FROM category")).isGreaterThanOrEqualTo(5);
		assertThat(number("SELECT count(*) FROM book WHERE visible AND quantity = 0")).isPositive();
		assertThat(number("SELECT count(*) FROM book WHERE NOT visible")).isPositive();
		assertThat(jdbc.sql("SELECT id FROM book_photo WHERE book_id IS NOT NULL").query(String.class).list())
				.isNotEmpty().allMatch(id -> Files.exists(photoDirectory.resolve(id + "-480.jpg")));
		mvc.perform(get("/api/books")).andExpect(status().isOk())
				.andExpect(jsonPath("$.books[0].title").value("Nhà giả kim"));
		mvc.perform(get("/api/books").param("q", "nguyen nhat anh")).andExpect(jsonPath("$.books.length()").value(3));
		mvc.perform(get("/api/store")).andExpect(jsonPath("$.checkoutOpen").value(true))
				.andExpect(jsonPath("$.paymentMethods.length()").value(2));
		assertTheOwnerCouldSaveEveryBook();
	}

	private void assertTheOwnerCouldSaveEveryBook() throws Exception {
		for (long id : jdbc.sql("SELECT id FROM book").query(Long.class).list()) {
			Map<String, Object> book = JsonPath.read(
					mvc.perform(get("/api/admin/books/{id}", id).with(user("owner").roles("OWNER"))).andReturn()
							.getResponse().getContentAsString(StandardCharsets.UTF_8), "$");
			List<Map<String, Object>> photos = JsonPath.read(book, "$.photos");
			book.put("photoIds", photos.stream().map(photo -> photo.get("id")).toList());
			book.put("loadedQuantity", book.get("quantity"));
			mvc.perform(put("/api/admin/books/{id}", id).with(user("owner").roles("OWNER")).with(csrf())
					.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(book)))
					.andExpect(status().is2xxSuccessful());
		}
	}

	/** A mistake on the server of the real store must never mix sample books with its own. */
	@ParameterizedTest
	@ValueSource(strings = { "INSERT INTO category (name) VALUES ('Mine')",
			"INSERT INTO customer (phone, password_hash, name) VALUES ('0900000123', 'hash', 'Mẫu')",
			"UPDATE store_setting SET phone = '0900000123'", "UPDATE store_setting SET delivery_fee = 0" })
	void refusesAStoreThatIsInUse(String use) {
		jdbc.sql(use).update();
		String before = snapshot();

		assertThatThrownBy(() -> sampleData.add()).hasMessageContaining("already in use");

		assertThat(snapshot()).isEqualTo(before);
	}

	@Test
	void refusesToRunTwice() throws Exception {
		sampleData.add();
		String before = snapshot();
		assertThatThrownBy(() -> sampleData.add()).hasMessageContaining("Nothing was changed");
		assertThat(snapshot()).isEqualTo(before);
	}

	private String snapshot() {
		return List.of("book", "category", "customer", "store_setting", "book_photo").stream()
				.map(table -> jdbc.sql("SELECT coalesce(string_agg(t::text, ';' ORDER BY t::text), '') FROM " + table + " t")
						.query(String.class).single())
				.collect(Collectors.joining("\n"));
	}

	private int number(String sql) {
		return jdbc.sql(sql).query(Integer.class).single();
	}
}
