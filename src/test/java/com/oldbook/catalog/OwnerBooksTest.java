package com.oldbook.catalog;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import com.oldbook.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
class OwnerBooksTest {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	JsonMapper json;

	long category;

	@BeforeEach
	void prepare() {
		jdbc.sql("DELETE FROM book_photo").update();
		jdbc.sql("DELETE FROM book").update();
		jdbc.sql("DELETE FROM category").update();
		category = jdbc.sql("INSERT INTO category (name) VALUES ('Văn học') RETURNING id").query(Long.class).single();
	}

	// Books

	@Test
	void savesAndReturnsEveryField() throws Exception {
		List<String> photos = photos(3);
		long id = add(book("photoIds", photos, "publisher", "NXB Mẫu", "publishedYear", 2013, "description", " Hay. "));
		send("GET", "/books/" + id, null).andExpect(status().isOk())
				.andExpect(jsonPath("$.title").value("Số đỏ"))
				.andExpect(jsonPath("$.author").value("Vũ Trọng Phụng"))
				.andExpect(jsonPath("$.categoryId").value(category))
				.andExpect(jsonPath("$.condition").value("GOOD"))
				.andExpect(jsonPath("$.conditionNotes").isEmpty())
				.andExpect(jsonPath("$.price").value(45000))
				.andExpect(jsonPath("$.quantity").value(1))
				.andExpect(jsonPath("$.visible").value(true))
				.andExpect(jsonPath("$.publisher").value("NXB Mẫu"))
				.andExpect(jsonPath("$.publishedYear").value(2013))
				.andExpect(jsonPath("$.description").value("Hay."))
				.andExpect(jsonPath("$.photos[*].id").value(contains(photos.toArray())));
	}

	static Stream<Arguments> invalidValues() {
		return Stream.of(
				Arguments.of("title", " ", "REQUIRED"),
				Arguments.of("title", "a".repeat(201), "LENGTH"),
				Arguments.of("author", null, "REQUIRED"),
				Arguments.of("author", "a".repeat(201), "LENGTH"),
				Arguments.of("categoryId", null, "REQUIRED"),
				Arguments.of("categoryId", -1, "INVALID"),
				Arguments.of("condition", null, "REQUIRED"),
				Arguments.of("conditionNotes", "a".repeat(1001), "LENGTH"),
				Arguments.of("price", null, "REQUIRED"),
				Arguments.of("price", 999, "RANGE"),
				Arguments.of("price", 100_000_001, "RANGE"),
				Arguments.of("quantity", null, "REQUIRED"),
				Arguments.of("quantity", -1, "RANGE"),
				Arguments.of("quantity", 1000, "RANGE"),
				Arguments.of("photoIds", List.of(), "REQUIRED"),
				Arguments.of("photoIds", List.of(UUID.randomUUID().toString()), "INVALID"));
	}

	@ParameterizedTest
	@MethodSource("invalidValues")
	void refusesInvalidValues(String field, Object value, String code) throws Exception {
		send("POST", "/books", book(field, value)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_INPUT"))
				.andExpect(jsonPath("$.fields[0].field").value(field))
				.andExpect(jsonPath("$.fields[0].code").value(code));
		assertThat(jdbc.sql("SELECT count(*) FROM book").query(Integer.class).single()).isZero();
	}

	@Test
	void acceptsTheHighestAndLowestValues() throws Exception {
		add(book("price", 1_000, "quantity", 0));
		add(book("price", 100_000_000, "quantity", 999, "photoIds", photos(6)));
		send("POST", "/books", book("photoIds", photos(7))).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].code").value("LENGTH"));
	}

	@ParameterizedTest
	@ValueSource(strings = { "FAIR", "WORN" })
	void needsNotesForADamagedBook(String condition) throws Exception {
		send("POST", "/books", book("condition", condition, "conditionNotes", " ")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("conditionNotes"))
				.andExpect(jsonPath("$.fields[0].code").value("REQUIRED"));
		add(book("condition", condition, "conditionNotes", "Gáy sờn"));
	}

	@Test
	void changesTheOrderOfPhotosAndReleasesRemovedOnes() throws Exception {
		List<String> photos = photos(3);
		long id = add(book("photoIds", photos));
		jdbc.sql("UPDATE book_photo SET created_at = now() - interval '30 days'").update();
		List<String> changed = List.of(photos.get(2), photos.get(0));
		send("PUT", "/books/" + id, book("photoIds", changed, "loadedQuantity", 1)).andExpect(status().isNoContent());

		send("GET", "/books/" + id, null).andExpect(jsonPath("$.photos[*].id").value(contains(changed.toArray())));
		assertThat(jdbc.sql("SELECT book_id IS NULL AND created_at > now() - interval '1 hour' FROM book_photo WHERE id = :id")
				.param("id", UUID.fromString(photos.get(1))).query(Boolean.class).single()).isTrue();
	}

	@Test
	void refusesAPhotoOfAnotherBookOrTheSamePhotoTwice() throws Exception {
		List<String> photos = photos(1);
		add(book("photoIds", photos));
		send("POST", "/books", book("photoIds", photos)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("photoIds"));
		String twice = photos(1).getFirst();
		send("POST", "/books", book("photoIds", List.of(twice, twice))).andExpect(status().isBadRequest());
	}

	@Test
	void savesNothingWhenAnOrderChangedTheQuantityMeanwhile() throws Exception {
		long id = add(book("quantity", 3));
		jdbc.sql("UPDATE book SET quantity = 2").update();
		Map<String, Object> edited = book("title", "Tên mới", "quantity", 5, "loadedQuantity", 3);
		send("PUT", "/books/" + id, edited).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("QUANTITY_CHANGED"))
				.andExpect(jsonPath("$.details.quantity").value(2));
		send("GET", "/books/" + id, null).andExpect(jsonPath("$.title").value("Số đỏ"))
				.andExpect(jsonPath("$.quantity").value(2));

		edited.put("loadedQuantity", 2);
		send("PUT", "/books/" + id, edited).andExpect(status().isNoContent());
		send("GET", "/books/" + id, null).andExpect(jsonPath("$.title").value("Tên mới"))
				.andExpect(jsonPath("$.quantity").value(5));
	}

	@Test
	void needsTheLoadedQuantityToChangeABook() throws Exception {
		long id = add(book());
		send("PUT", "/books/" + id, book()).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("loadedQuantity"));
	}

	@Test
	void hidesAndShowsABookWithoutTouchingItsQuantity() throws Exception {
		long id = add(book("quantity", 3));
		jdbc.sql("UPDATE book SET quantity = 2").update();
		send("PUT", "/books/" + id + "/visibility", Map.of("visible", false)).andExpect(status().isNoContent());
		send("GET", "/books/" + id, null).andExpect(jsonPath("$.visible").value(false))
				.andExpect(jsonPath("$.quantity").value(2));
		send("PUT", "/books/" + id + "/visibility", Map.of("visible", true)).andExpect(status().isNoContent());
		send("GET", "/books/" + id, null).andExpect(jsonPath("$.visible").value(true));
	}

	@Test
	void listsHiddenAndSoldOutBooksNewestFirst() throws Exception {
		List<String> photos = photos(2);
		add(book("title", "Cũ nhất", "photoIds", photos));
		add(book("title", "Đang ẩn", "visible", false));
		add(book("title", "Hết sách", "quantity", 0));
		send("GET", "/books", null).andExpect(status().isOk())
				.andExpect(jsonPath("$.books[*].title").value(contains("Hết sách", "Đang ẩn", "Cũ nhất")))
				.andExpect(jsonPath("$.books[1].visible").value(false))
				.andExpect(jsonPath("$.books[2].coverUrl").value("/photos/" + photos.getFirst() + "-480.jpg"))
				.andExpect(jsonPath("$.total").value(3));
	}

	@Test
	void splitsTheListIntoPages() throws Exception {
		for (int i = 1; i <= 21; i++) {
			add(book("title", "Sách " + i));
		}
		send("GET", "/books", null).andExpect(jsonPath("$.books").value(hasSize(20)))
				.andExpect(jsonPath("$.pages").value(2)).andExpect(jsonPath("$.total").value(21));
		send("GET", "/books?page=2", null).andExpect(jsonPath("$.books[*].title").value(contains("Sách 1")));
		send("GET", "/books?page=0", null).andExpect(status().isBadRequest());
	}

	@ParameterizedTest
	@ValueSource(strings = { "nguyen nhat anh", "NGUYỄN NHẬT ÁNH", "  mắt  biếc ", "MAT BIEC", "đang", "dang" })
	void searchesWithoutAccentsOrCapitals(String text) throws Exception {
		// The space after "Mắt" is one that websites use.
		add(book("title", "Mắt\u00a0biếc đang đọc", "author", "Nguyễn Nhật Ánh"));
		add(book());
		search(text).andExpect(jsonPath("$.books[*].title").value(contains("Mắt\u00a0biếc đang đọc")));
	}

	@Test
	void treatsSearchSymbolsAsText() throws Exception {
		add(book("title", "100% may mắn!"));
		add(book());
		search("100%").andExpect(jsonPath("$.total").value(1));
		search("mắn!").andExpect(jsonPath("$.total").value(1));
		search("s_").andExpect(jsonPath("$.total").value(0));
	}

	// Deleting

	@Test
	void deletesTheChosenBooksAndReleasesTheirPhotos() throws Exception {
		long first = add(book("title", "Một"));
		long second = add(book("title", "Hai", "visible", false));
		add(book("title", "Ba"));
		// A book that is already gone does not matter.
		delete(Map.of("ids", List.of(first, second, 0))).andExpect(status().isNoContent());
		search("").andExpect(jsonPath("$.books[*].title").value(contains("Ba")));
		send("GET", "/books/" + first, null).andExpect(status().isNotFound());
		send("PUT", "/books/" + first, book("loadedQuantity", 1)).andExpect(status().isNotFound());
		assertThat(jdbc.sql("SELECT count(*) FROM book_photo WHERE book_id IS NULL AND created_at > now() - interval '1 hour'")
				.query(Integer.class).single()).isGreaterThanOrEqualTo(2);
		mvc.perform(MockMvcRequestBuilders.get("/api/books/" + first)).andExpect(status().isNotFound());
	}

	@Test
	void deletesAllBooksThatASearchFinds() throws Exception {
		for (int i = 0; i < 21; i++) {
			add(book("title", "Sách cũ " + i));
		}
		add(book("title", "100% may mắn"));
		delete(Map.of("allFound", "%")).andExpect(status().isNoContent());
		search("").andExpect(jsonPath("$.total").value(21));
		add(book("title", "Khác"));
		delete(Map.of("allFound", "sach cu")).andExpect(status().isNoContent());
		search("").andExpect(jsonPath("$.books[*].title").value(contains("Khác")));
		delete(Map.of("allFound", "")).andExpect(status().isNoContent());
		search("").andExpect(jsonPath("$.total").value(0));
		send("DELETE", "/categories/" + category, null).andExpect(status().isNoContent());
	}

	@Test
	void deletesNothingWithoutAClearChoice() throws Exception {
		long id = add(book());
		for (Map<String, ?> unclear : List.<Map<String, ?>>of(Map.of(), Map.of("ids", List.of()), Map.of("ids", List.of(id), "allFound", ""))) {
			delete(unclear).andExpect(status().isBadRequest());
		}
		var request = MockMvcRequestBuilders.post("/api/admin/books/deletion").contentType(MediaType.APPLICATION_JSON)
				.content("{\"allFound\":\"\"}").with(csrf());
		mvc.perform(request).andExpect(status().isUnauthorized());
		// A customer is refused like a guest.
		mvc.perform(request.with(user("1").roles("CUSTOMER"))).andExpect(status().isUnauthorized());
		search("").andExpect(jsonPath("$.total").value(1));
	}

	private ResultActions delete(Map<String, ?> which) throws Exception {
		return send("POST", "/books/deletion", which);
	}

	// Categories

	@Test
	void countsAllBooksInACategory() throws Exception {
		add(book("visible", false));
		add(book("quantity", 0));
		send("POST", "/categories", Map.of("name", " Đời sống ")).andExpect(status().isCreated());
		send("POST", "/categories", Map.of("name", "Du lịch")).andExpect(status().isCreated());
		send("GET", "/categories", null).andExpect(status().isOk())
				.andExpect(jsonPath("$[*].name").value(contains("Du lịch", "Đời sống", "Văn học")))
				.andExpect(jsonPath("$[*].bookCount").value(contains(0, 0, 2)));
	}

	@Test
	void allowsEachCategoryNameOnce() throws Exception {
		// The last one looks the same but uses separate characters for the accents.
		for (String taken : List.of("Văn học", "VĂN HỌC", "Va\u0306n ho\u0323c")) {
			send("POST", "/categories", Map.of("name", taken)).andExpect(status().isConflict())
					.andExpect(jsonPath("$.code").value("CATEGORY_NAME_TAKEN"));
		}
		send("POST", "/categories", Map.of("name", "Thiếu nhi")).andExpect(status().isCreated());
		send("PUT", "/categories/" + category, Map.of("name", "thiếu nhi")).andExpect(status().isConflict());
		send("PUT", "/categories/" + category, Map.of("name", "VĂN học")).andExpect(status().isNoContent());
		send("POST", "/categories", Map.of("name", " ")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].code").value("REQUIRED"));
	}

	@Test
	void deletesOnlyUnusedCategories() throws Exception {
		add(book("visible", false));
		send("DELETE", "/categories/" + category, null).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("CATEGORY_IN_USE"));
		jdbc.sql("DELETE FROM book_photo").update();
		jdbc.sql("DELETE FROM book").update();
		send("DELETE", "/categories/" + category, null).andExpect(status().isNoContent());
		send("GET", "/categories", null).andExpect(jsonPath("$").isEmpty());
	}

	@Test
	void answersNotFoundForUnknownNumbers() throws Exception {
		send("GET", "/books/-1", null).andExpect(status().isNotFound());
		send("PUT", "/books/-1", book("loadedQuantity", 1)).andExpect(status().isNotFound());
		send("PUT", "/books/-1/visibility", Map.of("visible", true)).andExpect(status().isNotFound());
		send("PUT", "/categories/-1", Map.of("name", "a")).andExpect(status().isNotFound());
	}

	/** A valid book, with some values replaced: field name, value, field name, value. */
	private Map<String, Object> book(Object... changes) {
		Map<String, Object> book = new HashMap<>(Map.of("title", "Số đỏ", "author", "Vũ Trọng Phụng", "categoryId",
				category, "condition", "GOOD", "price", 45000, "quantity", 1, "visible", true));
		for (int i = 0; i < changes.length; i += 2) {
			book.put((String) changes[i], changes[i + 1]);
		}
		if (!Arrays.asList(changes).contains("photoIds")) {
			book.put("photoIds", photos(1));
		}
		return book;
	}

	private List<String> photos(int count) {
		return Stream.generate(UUID::randomUUID).limit(count)
				.peek(id -> jdbc.sql("INSERT INTO book_photo (id) VALUES (:id)").param("id", id).update())
				.map(UUID::toString).toList();
	}

	private long add(Map<String, Object> book) throws Exception {
		String answer = send("POST", "/books", book).andExpect(status().isCreated()).andReturn().getResponse()
				.getContentAsString();
		return JsonPath.<Integer>read(answer, "$.id");
	}

	private ResultActions search(String text) throws Exception {
		return mvc.perform(MockMvcRequestBuilders.get("/api/admin/books").param("q", text).with(user("owner").roles("OWNER")))
				.andExpect(status().isOk());
	}

	private ResultActions send(String method, String address, Object body) throws Exception {
		var request = MockMvcRequestBuilders.request(HttpMethod.valueOf(method), "/api/admin" + address)
				.with(user("owner").roles("OWNER")).with(csrf());
		if (body != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
		}
		return mvc.perform(request);
	}
}
