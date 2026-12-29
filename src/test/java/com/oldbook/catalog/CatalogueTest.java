package com.oldbook.catalog;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.oldbook.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
class CatalogueTest {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	long novels;
	long science;

	@BeforeEach
	void prepare() {
		jdbc.sql("DELETE FROM book_photo").update();
		jdbc.sql("DELETE FROM book").update();
		jdbc.sql("DELETE FROM category").update();
		jdbc.sql("UPDATE store_setting SET delivery_fee = 30000, free_delivery_from = 500000").update();
		novels = category("Văn học");
		science = category("Khoa học");
	}

	@Test
	void listsOnlyBooksThatCanBeBoughtNewestFirst() throws Exception {
		book("Cũ nhất").save();
		book("Đang ẩn").visible(false).save();
		book("Đã bán").quantity(0).save();
		long newest = book("Mới nhất").save();
		list("").andExpect(jsonPath("$.books[*].title").value(contains("Mới nhất", "Cũ nhất")))
				.andExpect(jsonPath("$.books[0].id").value(newest))
				.andExpect(jsonPath("$.books[0].author").value("Tác giả"))
				.andExpect(jsonPath("$.books[0].condition").value("GOOD"))
				.andExpect(jsonPath("$.books[0].price").value(50000))
				.andExpect(jsonPath("$.books[0].coverUrl").isNotEmpty())
				.andExpect(jsonPath("$.total").value(2));
	}

	@ParameterizedTest
	@ValueSource(strings = { "nguyen nhat anh", "NGUYỄN nhật", "mat biec", "mat\0 biec" })
	void searchesWithoutAccentsOrCapitals(String text) throws Exception {
		book("Mắt biếc").author("Nguyễn Nhật Ánh").save();
		book("Số đỏ").save();
		mvc.perform(get("/api/books").param("q", text))
				.andExpect(jsonPath("$.books[*].title").value(contains("Mắt biếc")));
	}

	@ParameterizedTest
	@ValueSource(strings = { "%", "_", "!", "\\", "'" })
	void treatsSearchSymbolsAsText(String symbol) throws Exception {
		book("Có ký hiệu " + symbol).save();
		book("Không có").save();
		mvc.perform(get("/api/books").param("q", symbol)).andExpect(jsonPath("$.total").value(1));
	}

	@Test
	void combinesFiltersWithEachOtherAndWithSearch() throws Exception {
		book("Sách A").condition("LIKE_NEW").price(20000).save();
		book("Sách B").condition("WORN").price(30000).save();
		book("Sách C").category(science).condition("LIKE_NEW").price(40000).save();
		book("Truyện D").category(science).condition("GOOD").price(50000).save();

		expectTitles("category=" + science, "Truyện D", "Sách C");
		expectTitles("category=" + science + "&category=" + novels, "Truyện D", "Sách C", "Sách B", "Sách A");
		expectTitles("condition=LIKE_NEW&condition=WORN", "Sách C", "Sách B", "Sách A");
		expectTitles("minPrice=30000&maxPrice=40000", "Sách C", "Sách B");
		expectTitles("q=sach&category=" + science, "Sách C");
		expectTitles("q=sach&category=" + novels + "&condition=LIKE_NEW&maxPrice=25000", "Sách A");
		list("?minPrice=60000").andExpect(jsonPath("$.books").isEmpty()).andExpect(jsonPath("$.total").value(0));
	}

	@Test
	void sortsTitlesByTheVietnameseAlphabet() throws Exception {
		for (String title : new String[] { "Đất rừng", "dế mèn", "Ăn mày", "Ánh sáng", "Bến quê", "Em", "An" }) {
			book(title).save();
		}
		expectTitles("sort=TITLE_ASC", "An", "Ánh sáng", "Ăn mày", "Bến quê", "dế mèn", "Đất rừng", "Em");
		expectTitles("sort=TITLE_DESC", "Em", "Đất rừng", "dế mèn", "Bến quê", "Ăn mày", "Ánh sáng", "An");
	}

	@Test
	void sortsByPriceTogetherWithSearchAndFilters() throws Exception {
		book("Sách A").price(30000).save();
		book("Sách B").price(20000).save();
		book("Sách C").price(30000).save();
		book("Truyện D").price(10000).save();

		// With the same price, the newest book is first.
		expectTitles("q=sach&sort=PRICE_ASC", "Sách B", "Sách C", "Sách A");
		expectTitles("q=sach&sort=PRICE_DESC", "Sách C", "Sách A", "Sách B");
		expectTitles("minPrice=20000&sort=NEWEST", "Sách C", "Sách B", "Sách A");
	}

	@Test
	void sortsTheBestConditionFirst() throws Exception {
		book("Khá").condition("FAIR").save();
		book("Tốt, cũ hơn").condition("GOOD").save();
		book("Cũ nhiều").condition("WORN").save();
		book("Như mới").condition("LIKE_NEW").save();
		book("Tốt, mới hơn").condition("GOOD").save();
		expectTitles("sort=CONDITION", "Như mới", "Tốt, mới hơn", "Tốt, cũ hơn", "Khá", "Cũ nhiều");
		expectTitles("sort=CONDITION&q=tot", "Tốt, mới hơn", "Tốt, cũ hơn");
	}

	@Test
	void showsEveryBookOnceWhenPricesAreEqual() throws Exception {
		for (int i = 1; i <= 22; i++) {
			book("Sách " + i).save();
		}
		list("?sort=PRICE_ASC").andExpect(jsonPath("$.books[0].title").value("Sách 22"))
				.andExpect(jsonPath("$.books[19].title").value("Sách 3"));
		expectTitles("sort=PRICE_ASC&page=2", "Sách 2", "Sách 1");
	}

	@ParameterizedTest
	@CsvSource({ "condition=NEW", "page=0", "minPrice=abc", "category=x", "sort=title" })
	void refusesInvalidFilters(String query) throws Exception {
		mvc.perform(get("/api/books?" + query)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_INPUT"));
	}

	@Test
	void showsTwentyBooksPerPage() throws Exception {
		for (int i = 1; i <= 21; i++) {
			book("Sách " + i).save();
		}
		list("").andExpect(jsonPath("$.books").value(hasSize(20))).andExpect(jsonPath("$.pages").value(2));
		expectTitles("page=2", "Sách 1");
		list("?page=3").andExpect(jsonPath("$.books").isEmpty());
	}

	@Test
	void opensASoldBookButNotAHiddenOne() throws Exception {
		long sold = book("Đã bán").quantity(0).save();
		long hidden = book("Đang ẩn").visible(false).save();
		mvc.perform(get("/api/books/" + sold)).andExpect(status().isOk())
				.andExpect(jsonPath("$.quantity").value(0))
				.andExpect(jsonPath("$.category").value("Văn học"))
				.andExpect(jsonPath("$.photos").value(hasSize(1)));
		mvc.perform(get("/api/books/" + hidden)).andExpect(status().isNotFound());
		mvc.perform(get("/api/books/-1")).andExpect(status().isNotFound());
	}

	@Test
	void leavesOutCategoriesWithoutAnAvailableBook() throws Exception {
		book("A").save();
		book("B").save();
		book("C").quantity(0).save();
		book("D").category(science).visible(false).save();
		mvc.perform(get("/api/categories")).andExpect(jsonPath("$[*].name").value(contains("Văn học")))
				.andExpect(jsonPath("$[0].bookCount").value(2));
	}

	@Test
	void checksEveryBookInTheCart() throws Exception {
		long available = book("Còn").price(45000).quantity(3).save();
		long tooFew = book("Còn ít").price(10000).quantity(1).save();
		long sold = book("Đã bán").quantity(0).save();
		long hidden = book("Đang ẩn").visible(false).save();
		checkCart(available, 2, tooFew, 2, sold, 1, hidden, 1).andExpect(status().isOk())
				.andExpect(jsonPath("$.items[*].available").value(contains(3, 1, 0, 0)))
				.andExpect(jsonPath("$.items[0].book.price").value(45000))
				.andExpect(jsonPath("$.items[2].book.title").value("Đã bán"))
				.andExpect(jsonPath("$.items[3].book").isEmpty())
				.andExpect(jsonPath("$.subtotal").value(100000))
				.andExpect(jsonPath("$.deliveryFee").value(30000))
				.andExpect(jsonPath("$.checkoutOpen").value(true))
				.andExpect(jsonPath("$.tooManyCopies").value(false));
	}

	@Test
	void deliversFreeFromAnAmount() throws Exception {
		long book = book("Đắt").price(250000).quantity(2).save();
		long cheap = book("Rẻ").price(249999).quantity(1).save();
		checkCart(book, 2).andExpect(jsonPath("$.deliveryFee").value(0))
				.andExpect(jsonPath("$.freeDeliveryFrom").value(500000));
		checkCart(book, 1, cheap, 1).andExpect(jsonPath("$.deliveryFee").value(30000))
				.andExpect(jsonPath("$.freeDeliveryFrom").isEmpty());

		// Not because of the amount.
		jdbc.sql("UPDATE store_setting SET delivery_fee = 0").update();
		checkCart(book, 2).andExpect(jsonPath("$.deliveryFee").value(0))
				.andExpect(jsonPath("$.freeDeliveryFrom").isEmpty());
		jdbc.sql("UPDATE store_setting SET delivery_fee = 30000, free_delivery_from = NULL").update();
		checkCart(book, 2).andExpect(jsonPath("$.deliveryFee").value(30000));
	}

	@Test
	void limitsACartToTenCopies() throws Exception {
		long first = book("A").quantity(20).save();
		long second = book("B").quantity(20).save();
		checkCart(first, 9, second, 1).andExpect(jsonPath("$.tooManyCopies").value(false))
				.andExpect(jsonPath("$.maxCopies").value(10));
		checkCart(first, 9, second, 2).andExpect(jsonPath("$.tooManyCopies").value(true));
	}

	@Test
	void refusesACartWithTheSameBookTwice() throws Exception {
		long book = book("A").quantity(3).save();
		checkCart(book, 2, book, 2).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("items"));
	}

	@Test
	void acceptsAnEmptyCartWhileCheckoutIsClosed() throws Exception {
		jdbc.sql("UPDATE store_setting SET delivery_fee = NULL").update();
		checkCart().andExpect(jsonPath("$.items").isEmpty()).andExpect(jsonPath("$.checkoutOpen").value(false))
				.andExpect(jsonPath("$.deliveryFee").isEmpty());
	}

	@Test
	void searchesFiveThousandBooksWithinASecond() throws Exception {
		jdbc.sql("""
				INSERT INTO book (title, author, category_id, condition, price, quantity, visible, search_text)
				SELECT 'Tựa sách số ' || n, 'Nguyễn Văn ' || n, :category, 'GOOD', 1000 + n, 1, true,
				       'tua sach so ' || n || ' nguyen van ' || n
				FROM generate_series(1, 5000) n
				""").param("category", novels).update();
		jdbc.sql("INSERT INTO book_photo (id, book_id, position) SELECT gen_random_uuid(), id, 0 FROM book").update();
		list("?q=warm-up");
		for (String query : new String[] { "", "?q=nguyen van 4999", "?q=van&condition=GOOD&minPrice=2000&page=300",
				"?q=khong co", "?sort=TITLE_ASC&page=300", "?q=van&sort=PRICE_DESC",
				"?sort=CONDITION&page=300" }) {
			long start = System.nanoTime();
			list(query);
			long millis = (System.nanoTime() - start) / 1_000_000;
			System.out.println("5,000 books, '" + query + "': " + millis + " ms");
			assertThat(millis).isLessThan(1000);
		}
	}

	private ResultActions list(String query) throws Exception {
		return mvc.perform(get("/api/books" + query)).andExpect(status().isOk());
	}

	private void expectTitles(String query, String... titles) throws Exception {
		list("?" + query).andExpect(jsonPath("$.books[*].title").value(contains(titles)));
	}

	/** Book number, quantity, book number, quantity. */
	private ResultActions checkCart(long... items) throws Exception {
		StringBuilder json = new StringBuilder();
		for (int i = 0; i < items.length; i += 2) {
			json.append(i == 0 ? "" : ",").append("{\"bookId\":%d,\"quantity\":%d}".formatted(items[i], items[i + 1]));
		}
		return mvc.perform(post("/api/cart/check").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"items\":[" + json + "]}"));
	}

	private long category(String name) {
		return jdbc.sql("INSERT INTO category (name) VALUES (:name) RETURNING id").param("name", name)
				.query(Long.class).single();
	}

	private BookBuilder book(String title) {
		return new BookBuilder(title);
	}

	private class BookBuilder {

		private final String title;
		private String author = "Tác giả";
		private long category = novels;
		private String condition = "GOOD";
		private int price = 50000;
		private int quantity = 1;
		private boolean visible = true;

		BookBuilder(String title) {
			this.title = title;
		}

		BookBuilder author(String value) {
			author = value;
			return this;
		}

		BookBuilder category(long value) {
			category = value;
			return this;
		}

		BookBuilder condition(String value) {
			condition = value;
			return this;
		}

		BookBuilder price(int value) {
			price = value;
			return this;
		}

		BookBuilder quantity(int value) {
			quantity = value;
			return this;
		}

		BookBuilder visible(boolean value) {
			visible = value;
			return this;
		}

		long save() {
			long id = jdbc.sql("""
					INSERT INTO book (title, author, category_id, condition, price, quantity, visible, search_text)
					VALUES (:title, :author, :category, :condition, :price, :quantity, :visible, :search) RETURNING id
					""")
					.param("title", title).param("author", author).param("category", category)
					.param("condition", condition).param("price", price).param("quantity", quantity)
					.param("visible", visible)
					.param("search", com.oldbook.common.Text.forSearch(title + " " + author))
					.query(Long.class).single();
			jdbc.sql("INSERT INTO book_photo (id, book_id, position) VALUES (:id, :book, 0)")
					.param("id", UUID.randomUUID()).param("book", id).update();
			return id;
		}
	}
}
