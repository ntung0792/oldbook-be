package com.oldbook.order;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import com.oldbook.IntegrationTest;
import com.oldbook.signin.Logins;
import com.oldbook.signin.Person;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class CustomerOrdersTest extends OrderTestBase {

	@Autowired
	TransactionTemplate transaction;

	@Autowired
	Logins logins;

	Cookie customer;
	Cookie other;
	long book;

	@BeforeEach
	void addCustomers() throws Exception {
		// Other tests that use the same database can leave customers behind.
		deleteCustomers();
		customer = register("0900000123");
		other = register("0900000456");
		jdbc.sql("DELETE FROM attempt").update();
		book = book("Nhà giả kim", 50000, 9);
	}

	@AfterEach
	void deleteCustomers() {
		jdbc.sql("DELETE FROM customer").update();
	}

	@Test
	void showsAnAccountOrderWithFullDetails() throws Exception {
		String code = code(placeAs(customer, forAccount().with("paymentMethod", "\"BANK_TRANSFER\"")
				.with("deliveryNote", "\"Gọi trước\"")).andExpect(status().isCreated()));
		jdbc.sql("UPDATE orders SET owner_note = 'secret of the owner', shipping_code = 'VD1', carrier = 'A'").update();

		String body = open(customer, code).andExpect(status().isOk()).andExpect(content().json("""
				{"code":"%s","status":"NEW","paymentStatus":"UNPAID","paymentMethod":"BANK_TRANSFER",
				 "items":[{"title":"Nhà giả kim","condition":"GOOD","price":50000,"quantity":1}],
				 "subtotal":50000,"deliveryFee":30000,"total":80000,"recipientName":"Nguyễn Thị Mẫu",
				 "phone":"0900000123","province":"Thành phố Hồ Chí Minh","ward":"Phường Bến Thành",
				 "street":"12 Đường Mẫu","deliveryNote":"Gọi trước"}""".formatted(code)))
				.andExpect(jsonPath("$.bank.accountHolder").value("NGUYEN THI MAU"))
				.andExpect(jsonPath("$.shippingCode").value("VD1"))
				.andExpect(jsonPath("$.carrier").value("A"))
				.andReturn().getResponse().getContentAsString();
		assertThat(body).doesNotContain("secret", "ownerNote", "customerId", "version");
	}

	@Test
	void showsTransferDetailsOnlyWhileTheStoreWaitsForTheMoney() throws Exception {
		String code = code(placeAs(customer, forAccount().with("paymentMethod", "\"BANK_TRANSFER\"")));
		for (String change : List.of("payment_status = 'PAID'", "payment_status = 'UNPAID', status = 'CANCELLED', cancel_reason = 'Hết sách'",
				"status = 'NEW', payment_method = 'CASH_ON_DELIVERY'")) {
			jdbc.sql("UPDATE orders SET " + change).update();
			open(customer, code).andExpect(status().isOk()).andExpect(jsonPath("$.bank").isEmpty());
		}
		open(customer, code).andExpect(jsonPath("$.cancelReason").value("Hết sách"));
	}

	@Test
	void givesTheSameAnswerForEveryOrderThatIsNotTheCustomers() throws Exception {
		String theirs = code(placeAs(other, forAccount()));
		// The same phone number and the same browser do not make a guest order the customer's.
		String guest = code(placeAs(customer, order(book, 1, 50000)));
		for (String code : List.of(theirs, guest, "ABCDEFGH")) {
			open(customer, code).andExpect(status().isNotFound())
					.andExpect(content().json("{\"code\":\"NOT_FOUND\",\"fields\":[]}"));
		}
		list(customer, 1).andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.orders").isEmpty());
	}

	@Test
	void ignoresAnAccountNamedInTheRequest() throws Exception {
		long theirs = customerId("0900000456");
		String code = code(placeAs(customer, forAccount().with("customerId", "" + theirs)));
		open(customer, code).andExpect(status().isOk());
		open(other, code).andExpect(status().isNotFound());
	}

	@Test
	void savesNothingWhenTheLoginHasEnded() throws Exception {
		logins.endAll(Person.customer(customerId("0900000123")));
		for (ResultActions refused : List.of(place(forAccount()), placeAs(customer, forAccount()))) {
			refused.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SIGN_IN_REQUIRED"));
		}
		assertNothingSaved();
		assertThat(quantity(book)).isEqualTo(9);
		place(order(book, 1, 50000).with("forAccount", "false")).andExpect(status().isCreated());
	}

	/** Even with an access token from before, which still names the normal role. */
	@Test
	void savesNothingWhileThePasswordIsTemporary() throws Exception {
		jdbc.sql("UPDATE customer SET temporary_until = now() + interval '1 hour'").update();
		placeAs(customer, forAccount()).andExpect(status().isUnauthorized());
		assertNothingSaved();
	}

	@Test
	void savesNothingForADisabledAccountAndKeepsItsOrders() throws Exception {
		String code = code(placeAs(customer, forAccount()));
		jdbc.sql("UPDATE customer SET disabled_at = now()").update();
		placeAs(customer, forAccount()).andExpect(status().isUnauthorized());
		assertThat(count("orders")).isEqualTo(1);
		assertThat(quantity(book)).isEqualTo(8);

		// The person can still order as a guest, with the same phone number.
		place(order(book, 1, 50000)).andExpect(status().isCreated());
		assertThat(jdbc.sql("SELECT customer_id FROM orders WHERE code = :code").param("code", code)
				.query(Long.class).single()).isEqualTo(customerId("0900000123"));
	}

	@Test
	void savesARepeatedAccountOrderOnce() throws Exception {
		Input input = forAccount();
		var first = placeAs(customer, input);
		var second = mvc.perform(request(input)
				.cookie(customer, first.andReturn().getResponse().getCookie("browser")));
		assertThat(code(second)).isEqualTo(code(first));
		assertThat(count("orders")).isEqualTo(1);
		assertThat(quantity(book)).isEqualTo(8);
	}

	@Test
	void listsTheNewestOrdersFirstInPagesOfTen() throws Exception {
		for (int i = 1; i <= 12; i++) {
			addOrder("TEST-" + i, "0900000123", i);
		}
		addOrder("THEIRS", "0900000456", 20);
		jdbc.sql("UPDATE orders SET status = 'COMPLETED', payment_status = 'PAID' WHERE code = 'TEST-12'").update();
		jdbc.sql("UPDATE orders SET status = 'CANCELLED' WHERE code = 'TEST-11'").update();
		jdbc.sql("UPDATE orders SET status = 'SHIPPED' WHERE code = 'TEST-10'").update();

		list(customer, 1).andExpect(status().isOk())
				.andExpect(jsonPath("$.total").value(12))
				.andExpect(jsonPath("$.pages").value(2))
				.andExpect(jsonPath("$.unfinished.length()").value(10))
				.andExpect(jsonPath("$.unfinished[0]").value("TEST-1"))
				.andExpect(jsonPath("$.unfinished[9]").value("TEST-10"))
				.andExpect(jsonPath("$.orders.length()").value(10))
				.andExpect(jsonPath("$.orders[0].code").value("TEST-12"))
				.andExpect(jsonPath("$.orders[0].status").value("COMPLETED"))
				.andExpect(jsonPath("$.orders[0].paymentStatus").value("PAID"))
				.andExpect(jsonPath("$.orders[0].total").value(80000))
				.andExpect(jsonPath("$.orders[9].code").value("TEST-3"))
				.andExpect(jsonPath("$.orders[*].items[0].title", everyItem(is("Nhà giả kim"))));
		list(customer, 2).andExpect(jsonPath("$.orders.length()").value(2))
				.andExpect(jsonPath("$.orders[1].code").value("TEST-1"));
		list(customer, 0).andExpect(status().isBadRequest());
	}

	@Test
	void keepsTheOrderInTheAccountWhenTheOwnerCorrectsThePhoneNumber() throws Exception {
		String code = code(placeAs(customer, forAccount()));
		mvc.perform(put("/api/admin/orders/{code}/delivery", code).with(user("owner").roles("OWNER")).with(csrf())
				.contentType(MediaType.APPLICATION_JSON).content("""
						{"version":0,"recipientName":"Mẫu","phone":"0900000456","province":"Hà Nội","ward":"Phường",
						 "street":"12 Đường Mẫu"}""")).andExpect(status().isOk());
		open(customer, code).andExpect(status().isOk()).andExpect(jsonPath("$.phone").value("0900000456"));
		open(other, code).andExpect(status().isNotFound());
	}

	@Test
	void refusesGuestsAndTheOwner() throws Exception {
		for (String address : List.of("/api/customer/orders", "/api/customer/orders/ABCDEFGH")) {
			mvc.perform(get(address)).andExpect(status().isUnauthorized());
			mvc.perform(get(address).with(user("owner").roles("OWNER"))).andExpect(status().isUnauthorized());
		}
	}

	/** The customer deletes the account in one window while the order from another window arrives. */
	@Test
	void refusesTheOrderWhenTheAccountIsBeingDeleted() throws Exception {
		assertThat(placeWhile(() -> jdbc.sql("DELETE FROM customer WHERE phone = '0900000123'").update()))
				.isEqualTo(401);
		assertNothingSaved();
		assertThat(quantity(book)).isEqualTo(9);
	}

	@Test
	void refusesTheOrderWhenTheAccountIsBeingDisabled() throws Exception {
		assertThat(placeWhile(() -> jdbc.sql("UPDATE customer SET disabled_at = now()").update())).isEqualTo(401);
		assertNothingSaved();
	}

	@Test
	void keepsAnOrderThatWasSavedJustBeforeTheAccountIsDeleted() throws Exception {
		String code = code(placeAs(customer, forAccount()));
		jdbc.sql("DELETE FROM customer WHERE phone = '0900000123'").update();
		assertThat(jdbc.sql("SELECT code FROM orders WHERE customer_id IS NULL").query(String.class).single())
				.isEqualTo(code);
		assertThat(quantity(book)).isEqualTo(8);
	}

	/** Starts the change, lets an order wait for it, and then finishes the change. Returns the answer's status. */
	private int placeWhile(Runnable change) throws Exception {
		var changed = new CountDownLatch(1);
		try (var threads = Executors.newFixedThreadPool(2)) {
			var other = threads.submit(() -> transaction.executeWithoutResult(status -> {
				change.run();
				changed.countDown();
				await().atMost(Duration.ofSeconds(30)).until(() -> jdbc.sql("""
						SELECT count(*) FROM pg_stat_activity
						WHERE wait_event_type = 'Lock' AND query LIKE '%FOR SHARE%'
						""").query(Integer.class).single() == 1);
			}));
			changed.await();
			var order = threads.submit(() -> placeAs(customer, forAccount()).andReturn().getResponse().getStatus());
			other.get();
			return order.get();
		}
	}

	private Input forAccount() {
		return order(book, 1, 50000).with("forAccount", "true");
	}

	private ResultActions placeAs(Cookie session, Input input) throws Exception {
		return mvc.perform(request(input).cookie(session));
	}

	private ResultActions open(Cookie session, String code) throws Exception {
		return mvc.perform(get("/api/customer/orders/{code}", code).cookie(session));
	}

	private ResultActions list(Cookie session, int page) throws Exception {
		return mvc.perform(get("/api/customer/orders").param("page", "" + page).cookie(session));
	}

	private Cookie register(String phone) throws Exception {
		return mvc.perform(post("/api/customer/account").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Mẫu\",\"phone\":\"" + phone + "\",\"password\":\"sách cũ hay\"}"))
				.andExpect(status().isCreated()).andReturn().getResponse().getCookie("customer-access");
	}

	private long customerId(String phone) {
		return jdbc.sql("SELECT id FROM customer WHERE phone = :phone").param("phone", phone).query(Long.class).single();
	}

	private void addOrder(String code, String phone, int day) {
		jdbc.sql("""
				WITH placed AS (
				    INSERT INTO orders (code, status, payment_status, payment_method, recipient_name, phone, province,
				        ward, street, delivery_fee, total, idempotency_key, browser_hash, customer_id, created_at)
				    VALUES (:code, 'NEW', 'UNPAID', 'CASH_ON_DELIVERY', 'Mẫu', :phone, 'Hà Nội', 'Phường', '12 Đường',
				        30000, 80000, gen_random_uuid(), 'hash', :customer, make_timestamptz(2026, 12, :day, 9, 0, 0))
				    RETURNING id)
				INSERT INTO order_item (order_id, book_id, title, condition, price, quantity)
				SELECT id, :book, 'Nhà giả kim', 'GOOD', 50000, 1 FROM placed
				""").param("code", code).param("phone", phone).param("customer", customerId(phone))
				.param("day", day).param("book", book).update();
	}
}
