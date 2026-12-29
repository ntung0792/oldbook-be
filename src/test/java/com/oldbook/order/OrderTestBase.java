package com.oldbook.order;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Books and requests for tests about orders. */
abstract class OrderTestBase {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	long category;

	@BeforeEach
	void prepare() {
		clear();
		category = jdbc.sql("INSERT INTO category (name) VALUES ('Văn học') RETURNING id").query(Long.class).single();
		jdbc.sql("""
				UPDATE store_setting SET delivery_fee = 30000, free_delivery_from = 500000,
				    bank_name = 'Ngân hàng A', bank_account_number = '0000 0000 0000',
				    bank_account_holder = 'NGUYEN THI MAU', bank_qr_code = NULL
				""").update();
	}

	@AfterEach
	void clear() {
		for (String table : List.of("order_email", "order_event", "order_item", "orders", "attempt", "book_photo", "book",
				"category")) {
			jdbc.sql("DELETE FROM " + table).update();
		}
	}

	long book(String title, int price, int quantity) {
		return jdbc.sql("""
				INSERT INTO book (title, author, category_id, condition, price, quantity, visible, search_text)
				VALUES (:title, 'Tác giả', :category, 'GOOD', :price, :quantity, true, '') RETURNING id
				""").param("title", title).param("category", category).param("price", price)
				.param("quantity", quantity).query(Long.class).single();
	}

	int quantity(long book) {
		return jdbc.sql("SELECT quantity FROM book WHERE id = :id").param("id", book).query(Integer.class).single();
	}

	int count(String table) {
		return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
	}

	void assertNothingSaved() {
		assertThat(count("orders") + count("order_item") + count("order_event") + count("attempt")).isZero();
	}

	ResultActions place(Input input) throws Exception {
		return mvc.perform(request(input));
	}

	ResultActions confirmation(String code, Cookie cookie) throws Exception {
		return mvc.perform(get("/api/orders/{code}/confirmation", code).cookie(cookie));
	}

	/** Sends all requests at the same moment and returns their HTTP statuses. */
	List<Integer> together(int number, RequestFactory requests) throws Exception {
		CyclicBarrier start = new CyclicBarrier(number);
		try (ExecutorService threads = Executors.newFixedThreadPool(number)) {
			List<Callable<Integer>> tasks = new ArrayList<>();
			for (int i = 0; i < number; i++) {
				var request = requests.create(i);
				tasks.add(() -> {
					start.await();
					return mvc.perform(request).andReturn().getResponse().getStatus();
				});
			}
			List<Integer> results = new ArrayList<>();
			for (Future<Integer> result : threads.invokeAll(tasks)) {
				results.add(result.get());
			}
			return results;
		}
	}

	interface RequestFactory {
		MockHttpServletRequestBuilder create(int number);
	}

	/** The order form as JSON values by field. */
	record Input(Map<String, String> fields) {

		Input with(String field, String json) {
			Map<String, String> changed = new LinkedHashMap<>(fields);
			changed.put(field, json);
			return new Input(changed);
		}

		String json() {
			return fields.entrySet().stream().map(e -> "\"" + e.getKey() + "\":" + e.getValue())
					.collect(Collectors.joining(",", "{", "}"));
		}
	}

	/** Book, quantity, price, book, quantity, price. */
	static Input order(long... books) {
		List<String> items = new ArrayList<>();
		for (int i = 0; i < books.length; i += 3) {
			items.add("{\"bookId\":%d,\"quantity\":%d,\"price\":%d}".formatted(books[i], books[i + 1], books[i + 2]));
		}
		return new Input(Map.of()).with("idempotencyKey", "\"" + UUID.randomUUID() + "\"")
				.with("items", items.toString())
				.with("deliveryFee", "30000")
				.with("recipientName", "\" Nguyễn Thị Mẫu \"")
				.with("phone", "\"0900 000 123\"")
				.with("province", "\"Thành phố Hồ Chí Minh\"")
				.with("ward", "\"Phường Bến Thành\"")
				.with("street", "\"12 Đường Mẫu\"")
				.with("deliveryNote", "\"\"")
				.with("paymentMethod", "\"CASH_ON_DELIVERY\"");
	}

	static MockHttpServletRequestBuilder request(Input input) {
		return post("/api/orders").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(input.json());
	}

	static RequestPostProcessor visitor(String address) {
		return request -> {
			request.setRemoteAddr(address);
			return request;
		};
	}

	static String code(ResultActions result) throws Exception {
		return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.code");
	}
}
