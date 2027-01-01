package com.oldbook.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import com.oldbook.IntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletResponse;

@IntegrationTest
class PlaceOrderTest extends OrderTestBase {

	@Test
	void savesTheOrderAndTakesTheCopiesOutOfStock() throws Exception {
		long first = book("Nhà giả kim", 55000, 1);
		long second = book("Hoàng tử bé", 58000, 3);
		String code = code(place(order(first, 1, 55000, second, 2, 58000)).andExpect(status().isCreated()));

		assertThat(code).matches("[A-Z2-9]{8}");
		assertThat(quantity(first)).isZero();
		assertThat(quantity(second)).isEqualTo(1);
		Map<String, Object> saved = jdbc.sql("SELECT * FROM orders").query().singleRow();
		assertThat(saved).containsEntry("code", code).containsEntry("status", "NEW")
				.containsEntry("payment_status", "UNPAID").containsEntry("phone", "0900000123")
				.containsEntry("recipient_name", "Nguyễn Thị Mẫu")
				.containsEntry("province", "Thành phố Hồ Chí Minh")
				.containsEntry("delivery_fee", 30000).containsEntry("total", 201000);
		assertThat(jdbc.sql("SELECT type FROM order_event").query(String.class).list()).containsExactly("PLACED");
	}

	@Test
	void showsTheConfirmationOnlyToTheBrowserThatPlacedTheOrder() throws Exception {
		jdbc.sql("UPDATE store_setting SET bank_qr_code = 'picture'").update();
		long book = book("Nhà giả kim", 55000, 2);
		MockHttpServletResponse response = place(order(book, 2, 55000).with("paymentMethod", "\"BANK_TRANSFER\""))
				.andReturn().getResponse();
		assertThat(response.getHeader("Set-Cookie")).contains("HttpOnly", "Secure", "SameSite=Strict",
				"Path=/api/orders");
		Cookie cookie = response.getCookie("browser");
		String code = JsonPath.read(response.getContentAsString(), "$.code");

		confirmation(code, cookie).andExpect(status().isOk())
				.andExpect(jsonPath("$.code").value(code))
				.andExpect(jsonPath("$.items[0].title").value("Nhà giả kim"))
				.andExpect(jsonPath("$.items[0].quantity").value(2))
				.andExpect(jsonPath("$.subtotal").value(110000))
				.andExpect(jsonPath("$.deliveryFee").value(30000))
				.andExpect(jsonPath("$.total").value(140000))
				.andExpect(jsonPath("$.paymentStatus").value("UNPAID"))
				.andExpect(jsonPath("$.bank.accountHolder").value("NGUYEN THI MAU"))
				.andExpect(jsonPath("$.bank.qrCode").value("picture"));
		confirmation(code, new Cookie("browser", "x")).andExpect(status().isNotFound());
		confirmation(code, new Cookie("browser", "")).andExpect(status().isNotFound());
		mvc.perform(get("/api/orders/{code}/confirmation", code)).andExpect(status().isNotFound());
		// The database does not contain the cookie itself.
		assertThat(jdbc.sql("SELECT browser_hash FROM orders").query(String.class).single())
				.isNotEqualTo(cookie.getValue());

		jdbc.sql("UPDATE orders SET payment_status = 'PAID'").update();
		confirmation(code, cookie).andExpect(jsonPath("$.paymentStatus").value("PAID"))
				.andExpect(jsonPath("$.bank").isEmpty());

		// Nobody should still pay for a cancelled order.
		jdbc.sql("UPDATE orders SET status = 'CANCELLED', payment_status = 'UNPAID'").update();
		confirmation(code, cookie).andExpect(jsonPath("$.bank").isEmpty());
	}

	@Test
	void keepsTheBrowserForItsNextOrder() throws Exception {
		long book = book("A", 50000, 2);
		Cookie cookie = place(order(book, 1, 50000)).andReturn().getResponse().getCookie("browser");
		MockHttpServletResponse second = mvc.perform(request(order(book, 1, 50000)).cookie(cookie))
				.andReturn().getResponse();
		assertThat(second.getCookie("browser").getValue()).isEqualTo(cookie.getValue());
	}

	@Test
	void keepsTheOrderAsItWasWhenTheBookChanges() throws Exception {
		long book = book("Tên cũ", 50000, 1);
		MockHttpServletResponse response = place(order(book, 1, 50000)).andReturn().getResponse();
		jdbc.sql("UPDATE book SET title = 'Tên mới', price = 90000, condition = 'WORN'").update();
		jdbc.sql("UPDATE store_setting SET delivery_fee = 99000").update();
		confirmation(JsonPath.read(response.getContentAsString(), "$.code"), response.getCookie("browser"))
				.andExpect(jsonPath("$.items[0].title").value("Tên cũ"))
				.andExpect(jsonPath("$.items[0].price").value(50000))
				.andExpect(jsonPath("$.items[0].condition").value("GOOD"))
				.andExpect(jsonPath("$.deliveryFee").value(30000))
				.andExpect(jsonPath("$.total").value(80000));
	}

	@Test
	void namesTheBooksThatAreNoLongerAvailable() throws Exception {
		long available = book("Còn", 50000, 5);
		long sold = book("Đã bán", 50000, 0);
		long tooFew = book("Còn ít", 50000, 1);
		long hidden = book("Đang ẩn", 50000, 5);
		jdbc.sql("UPDATE book SET visible = false WHERE id = :id").param("id", hidden).update();
		for (long[] refused : new long[][] { { sold, 1, 0 }, { tooFew, 2, 1 }, { hidden, 1, 0 }, { -1, 1, 0 } }) {
			place(order(available, 1, 50000, refused[0], refused[1], 50000)).andExpect(status().isConflict())
					.andExpect(jsonPath("$.code").value("BOOK_UNAVAILABLE"))
					.andExpect(jsonPath("$.details.books.length()").value(1))
					.andExpect(jsonPath("$.details.books[0].bookId").value(refused[0]))
					.andExpect(jsonPath("$.details.books[0].available").value(refused[2]));
		}
		assertNothingSaved();
		assertThat(quantity(available)).isEqualTo(5);
	}

	@Test
	void namesChangedPricesAndAChangedFee() throws Exception {
		long same = book("A", 50000, 5);
		long changed = book("B", 60000, 5);
		place(order(same, 1, 50000, changed, 1, 55000)).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("PRICE_CHANGED"))
				.andExpect(jsonPath("$.details.prices.length()").value(1))
				.andExpect(jsonPath("$.details.prices[0].bookId").value(changed))
				.andExpect(jsonPath("$.details.prices[0].price").value(60000))
				.andExpect(jsonPath("$.details.deliveryFee").doesNotExist());
		place(order(same, 1, 50000).with("deliveryFee", "0")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("PRICE_CHANGED"))
				.andExpect(jsonPath("$.details.deliveryFee").value(30000))
				.andExpect(jsonPath("$.details.prices").doesNotExist());
		assertNothingSaved();
	}

	@Test
	void deliversFreeFromAnAmountAndKeepsItInTheOrder() throws Exception {
		long book = book("A", 250000, 9);
		place(order(book, 2, 250000)).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("PRICE_CHANGED"))
				.andExpect(jsonPath("$.details.deliveryFee").value(0))
				.andExpect(jsonPath("$.details.freeDeliveryFrom").value(500000));
		place(order(book, 1, 250000).with("deliveryFee", "0")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.details.deliveryFee").value(30000))
				.andExpect(jsonPath("$.details.freeDeliveryFrom").doesNotExist());
		assertNothingSaved();

		MockHttpServletResponse response = place(order(book, 2, 250000).with("deliveryFee", "0"))
				.andExpect(status().isCreated()).andReturn().getResponse();
		jdbc.sql("UPDATE store_setting SET free_delivery_from = NULL").update();
		confirmation(JsonPath.read(response.getContentAsString(), "$.code"), response.getCookie("browser"))
				.andExpect(jsonPath("$.deliveryFee").value(0))
				.andExpect(jsonPath("$.freeDeliveryFrom").value(500000))
				.andExpect(jsonPath("$.total").value(500000));
	}

	@Test
	void usesTheNewPriceOfABookForFreeDelivery() throws Exception {
		long book = book("A", 490000, 1);
		place(order(book, 1, 500000).with("deliveryFee", "0")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.details.prices[0].price").value(490000))
				.andExpect(jsonPath("$.details.deliveryFee").value(30000));
	}

	@Test
	void sellsTheLastCopyOnlyOnce() throws Exception {
		long book = book("Cuốn cuối", 50000, 1);
		List<Integer> results = together(8, i -> request(order(book, 1, 50000).with("phone", "\"090000010" + i + "\""))
				.with(visitor("203.0.113." + i)));
		assertThat(results).containsOnlyOnce(201).filteredOn(result -> result == 409).hasSize(7);
		assertThat(quantity(book)).isZero();
		assertThat(count("orders")).isEqualTo(1);
	}

	@Test
	void doesNotBlockItselfWhenOrdersShareBooks() throws Exception {
		long first = book("A", 50000, 50);
		long second = book("B", 50000, 50);
		List<Integer> results = together(8, i -> request((i % 2 == 0 ? order(first, 1, 50000, second, 1, 50000)
				: order(second, 1, 50000, first, 1, 50000)).with("phone", "\"090000010" + i + "\""))
				.with(visitor("203.0.113." + i)));
		assertThat(results).containsOnly(201);
		assertThat(quantity(first)).isEqualTo(42);
	}

	@Test
	void createsOneOrderForRepeatedSubmits() throws Exception {
		long book = book("A", 50000, 10);
		Input same = order(book, 1, 50000);
		List<Integer> results = together(6, i -> request(same));
		assertThat(results).containsOnly(201);

		// Also later, without the cookie, when the first answer never arrived.
		MockHttpServletResponse again = place(same).andExpect(status().isCreated()).andReturn().getResponse();
		assertThat(count("orders")).isEqualTo(1);
		assertThat(quantity(book)).isEqualTo(9);
		confirmation(JsonPath.read(again.getContentAsString(), "$.code"), again.getCookie("browser"))
				.andExpect(status().isOk());

		mvc.perform(request(same).cookie(new Cookie("browser", "someone else"))).andExpect(status().isBadRequest());
	}

	@Test
	void acceptsAnyNumberOfCopiesInStock() throws Exception {
		long first = book("A", 50000, 300);
		long second = book("B", 50000, 20);
		place(order(first, 300, 50000, second, 15, 50000).with("deliveryFee", "0")).andExpect(status().isCreated());
		assertThat(quantity(first)).isZero();
		assertThat(quantity(second)).isEqualTo(5);
	}

	@Test
	void refusesATotalThatIsTooLargeToSave() throws Exception {
		long book = book("A", 100_000_000, 30);
		place(order(book, 21, 100_000_000).with("deliveryFee", "0")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("items"));
		assertNothingSaved();
		place(order(book, 20, 100_000_000).with("deliveryFee", "0")).andExpect(status().isCreated());
	}

	@Test
	void acceptsFiveOrdersAnHourFromOneVisitor() throws Exception {
		long book = book("A", 50000, 20);
		// Refused orders do not count.
		place(order(book, 1, 1)).andExpect(status().isConflict());
		for (int i = 0; i < 5; i++) {
			place(order(book, 1, 50000).with("phone", "\"090000010" + i + "\"")).andExpect(status().isCreated());
		}
		Input next = order(book, 1, 50000).with("phone", "\"0900000109\"");
		place(next).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("TOO_MANY_ORDERS"));
		mvc.perform(request(next).with(visitor("203.0.113.9"))).andExpect(status().isCreated());
		jdbc.sql("UPDATE attempt SET created_at = created_at - interval '61 minutes'").update();
		place(order(book, 1, 50000).with("phone", "\"0900000108\"")).andExpect(status().isCreated());
	}

	@Test
	void acceptsThreeNewOrdersForOnePhoneNumber() throws Exception {
		long book = book("A", 50000, 20);
		List<Integer> results = together(5, i -> request(order(book, 1, 50000)).with(visitor("203.0.113." + i)));
		assertThat(results).filteredOn(result -> result == 201).hasSize(3);
		assertThat(results).filteredOn(result -> result == 429).hasSize(2);

		place(order(book, 1, 50000).with("phone", "\"+84 900.000.123\"")).andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("TOO_MANY_NEW_ORDERS"));
		jdbc.sql("UPDATE orders SET status = 'CONFIRMED' WHERE id = (SELECT min(id) FROM orders)").update();
		place(order(book, 1, 50000)).andExpect(status().isCreated());
	}

	@Test
	void refusesOrdersWithoutADeliveryFee() throws Exception {
		long book = book("A", 50000, 1);
		jdbc.sql("UPDATE store_setting SET delivery_fee = NULL").update();
		place(order(book, 1, 50000)).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("CHECKOUT_CLOSED"));
		assertNothingSaved();
		jdbc.sql("UPDATE store_setting SET delivery_fee = 0").update();
		place(order(book, 1, 50000).with("deliveryFee", "0")).andExpect(status().isCreated());
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
			"recipientName | null | REQUIRED",
			"recipientName | \"  \" | REQUIRED",
			"recipientName | \" A \" | LENGTH",
			"phone | \"\" | REQUIRED",
			"phone | \"0900 000\" | INVALID",
			"phone | \"0281234567\" | INVALID",
			"province | null | REQUIRED",
			"ward | \" \" | REQUIRED",
			"street | \"1 A\" | LENGTH",
			"paymentMethod | null | REQUIRED",
			"deliveryFee | null | REQUIRED",
			"idempotencyKey | null | REQUIRED",
			"items | [] | REQUIRED" })
	void checksEveryField(String field, String value, String error) throws Exception {
		place(order(1, 1, 1).with(field, value)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields.length()").value(1))
				.andExpect(jsonPath("$.fields[0].field").value(field))
				.andExpect(jsonPath("$.fields[0].code").value(error));
	}

	@ParameterizedTest
	@CsvSource({ "recipientName,100", "ward,100", "street,200", "deliveryNote,500" })
	void checksTheLongestTexts(String field, int longest) throws Exception {
		long book = book("A", 50000, 1);
		place(order(book, 1, 50000).with(field, "\"" + "ă".repeat(longest + 1) + "\""))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields[0].code").value("LENGTH"));
		place(order(book, 1, 50000).with(field, "\"" + "ă".repeat(longest) + "\"")).andExpect(status().isCreated());
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', quoteCharacter = '`', value = { "province | \"Sài Gòn\"",
			"paymentMethod | \"CARD\"", "items | [{\"bookId\":1,\"quantity\":0,\"price\":1}]",
			"items | [{\"bookId\":1,\"quantity\":-1,\"price\":1}]",
			"items | [{\"bookId\":1,\"quantity\":1,\"price\":1},{\"bookId\":1,\"quantity\":1,\"price\":1}]" })
	void refusesOtherWrongValues(String field, String value) throws Exception {
		place(order(1, 1, 1).with(field, value)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_INPUT"));
	}

	@Test
	void savesAnEmailAddressOnlyWhenTheCustomerEntersOne() throws Exception {
		long book = book("A", 50000, 5);
		for (String none : List.of("null", "\"\"", "\"  \"")) {
			String code = code(place(order(book, 1, 50000).with("email", none)).andExpect(status().isCreated()));
			assertThat(savedEmail(code)).isNull();
			jdbc.sql("UPDATE orders SET status = 'CANCELLED'").update();
		}
		String code = code(place(order(book, 1, 50000).with("email", "\" Khach.Hang+sach@mail.example.com \"")));
		assertThat(savedEmail(code)).isEqualTo("Khach.Hang+sach@mail.example.com");
		// Without settings for emails, none is prepared.
		assertThat(count("order_email")).isZero();
	}

	private String savedEmail(String code) {
		return (String) jdbc.sql("SELECT email FROM orders WHERE code = :code").param("code", code).query()
				.singleRow().get("email");
	}

	@ParameterizedTest
	@ValueSource(strings = { "khach", "khach@", "@example.com", "khach@example", "a b@example.com", "a@example.com,b@example.com",
			"a@example.com\\nBcc: b@example.com", "a@example.com\\r\\nb@example.com", "Khách <a@example.com>", ".a@example.com",
			"a..b@example.com", "khách@example.com" })
	void refusesAnythingButOneOrdinaryEmailAddress(String email) throws Exception {
		place(order(1, 1, 1).with("email", "\"" + email + "\"")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("email"))
				.andExpect(jsonPath("$.fields[0].code").value("INVALID"));
	}

	@Test
	void refusesAVeryLongEmailAddress() throws Exception {
		place(order(1, 1, 1).with("email", "\"" + "a".repeat(243) + "@example.com\"")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("email"))
				.andExpect(jsonPath("$.fields[0].code").value("LENGTH"));
	}

	@Test
	void acceptsBankTransferOnlyWithBankDetails() throws Exception {
		jdbc.sql("UPDATE store_setting SET bank_account_number = NULL").update();
		long book = book("A", 50000, 5);
		Input transfer = order(book, 1, 50000).with("paymentMethod", "\"BANK_TRANSFER\"");
		place(transfer).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("PAYMENT_METHOD_UNAVAILABLE"));
		place(order(book, 1, 50000)).andExpect(status().isCreated());
		jdbc.sql("UPDATE store_setting SET bank_name = 'A', bank_account_number = '1', bank_account_holder = 'B'")
				.update();
		place(transfer).andExpect(status().isCreated());
	}
}
