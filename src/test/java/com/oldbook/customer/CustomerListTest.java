package com.oldbook.customer;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.oldbook.IntegrationTest;
import com.oldbook.common.Text;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The owner looks through the customer accounts. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class CustomerListTest {

	private static final String PASSWORD_HASH = "hash-of-the-password";
	private static final String SUBJECT = "google-subject-1";

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	long first;
	long second;

	@BeforeEach
	void prepare() {
		clear();
		first = customer("Nguyễn Thị Ánh", "0900000123", 1);
		second = customer("Đỗ Văn Thử", null, 2);
		jdbc.sql("""
				INSERT INTO external_identity (provider, subject, customer_id, email)
				VALUES ('GOOGLE', :subject, :customer, 'Thu.Do@example.com')
				""").param("subject", SUBJECT).param("customer", second).update();
	}

	@AfterEach
	void clear() {
		for (String table : List.of("orders", "customer")) {
			jdbc.sql("DELETE FROM " + table).update();
		}
	}

	@Test
	void listsTheNewestCustomersFirst() throws Exception {
		addOrder("AAAAAAA1", first);
		addOrder("AAAAAAA2", first);
		addOrder("AAAAAAA3", null);
		jdbc.sql("UPDATE customer SET disabled_at = now() WHERE id = :id").param("id", second).update();

		String body = list("").andExpect(jsonPath("$.total").value(2)).andExpect(jsonPath("$.pages").value(1))
				.andExpect(jsonPath("$.customers[*].name").value(contains("Đỗ Văn Thử", "Nguyễn Thị Ánh")))
				.andExpect(jsonPath("$.customers[0].phone").isEmpty())
				.andExpect(jsonPath("$.customers[0].googleLinked").value(true))
				.andExpect(jsonPath("$.customers[0].googleEmail").value("Thu.Do@example.com"))
				.andExpect(jsonPath("$.customers[0].orders").value(0))
				.andExpect(jsonPath("$.customers[0].disabled").value(true))
				.andExpect(jsonPath("$.customers[1].id").value(first))
				.andExpect(jsonPath("$.customers[1].phone").value("0900000123"))
				.andExpect(jsonPath("$.customers[1].googleLinked").value(false))
				.andExpect(jsonPath("$.customers[1].orders").value(2))
				.andExpect(jsonPath("$.customers[1].registeredAt").value("2026-01-01T00:00:00Z"))
				.andExpect(jsonPath("$.customers[1].disabled").value(false))
				.andReturn().getResponse().getContentAsString();
		assertThat(body).doesNotContain(PASSWORD_HASH, SUBJECT);
	}

	@ParameterizedTest
	@CsvSource({ "nguyen, Ánh", "NGUYỄN  thị, Ánh", "thi anh, Ánh", "do van, Thử", "Đỗ, Thử", "0900 000, Ánh",
			"+84900000123, Ánh", "0123, Ánh", "thu.do@, Thử", "EXAMPLE.com, Thử", "., Thử" })
	void findsAPartOfTheNamePhoneNumberOrEmailAddress(String text, String found) throws Exception {
		list(text).andExpect(jsonPath("$.customers[*].id").value(contains((int) (found.equals("Ánh") ? first : second))));
	}

	@Test
	void showsAndFindsTheOtherNamesOfAnAccount() throws Exception {
		jdbc.sql("UPDATE customer SET account_email = 'saved@example.org', nickname = 'Mot.Sach' WHERE id = :id")
				.param("id", first).update();
		for (String text : List.of("SAVED@", "mot.s")) {
			list(text).andExpect(jsonPath("$.customers[*].id").value(contains((int) first)))
					.andExpect(jsonPath("$.customers[0].email").value("saved@example.org"))
					.andExpect(jsonPath("$.customers[0].nickname").value("Mot.Sach"));
		}
		open(first).andExpect(jsonPath("$.email").value("saved@example.org"))
				.andExpect(jsonPath("$.emailVerified").value(false))
				.andExpect(jsonPath("$.nickname").value("Mot.Sach")).andExpect(jsonPath("$.googleEmail").isEmpty());
	}

	@Test
	void showsWhetherAnAddressIsVerified() throws Exception {
		jdbc.sql("INSERT INTO email_verification (customer_id, address) VALUES (:id, 'new@example.org')")
				.param("id", first).update();
		list("new@").andExpect(jsonPath("$.customers[0].email").value("new@example.org"))
				.andExpect(jsonPath("$.customers[0].emailVerified").value(false));
		open(first).andExpect(jsonPath("$.email").value("new@example.org"))
				.andExpect(jsonPath("$.emailVerified").value(false));

		// The verified address stays until the new one is verified.
		jdbc.sql("UPDATE customer SET account_email = 'a@example.org', verified_email = 'a@example.org' WHERE id = :id")
				.param("id", first).update();
		list("a@ex").andExpect(jsonPath("$.customers[0].email").value("a@example.org"))
				.andExpect(jsonPath("$.customers[0].emailVerified").value(true));
		open(first).andExpect(jsonPath("$.email").value("a@example.org"))
				.andExpect(jsonPath("$.emailVerified").value(true));
	}

	@Test
	void showsAndFindsTheContactNumberOfAGoogleAccount() throws Exception {
		jdbc.sql("UPDATE customer SET contact_phone = '0900000789' WHERE id = :id").param("id", second).update();
		list("0900 000 789").andExpect(jsonPath("$.customers[*].id").value(contains((int) second)))
				.andExpect(jsonPath("$.customers[0].contactPhone").value("0900000789"))
				.andExpect(jsonPath("$.customers[0].phone").isEmpty());
		open(second).andExpect(jsonPath("$.contactPhone").value("0900000789"))
				.andExpect(jsonPath("$.phone").isEmpty());
	}

	@ParameterizedTest
	@ValueSource(strings = { "%", "_", "!", "không có ai", "0900 999 999" })
	void findsNobody(String text) throws Exception {
		list(text).andExpect(jsonPath("$.customers").value(empty())).andExpect(jsonPath("$.pages").value(0));
	}

	/** The database fills in the search text itself, in the same way as the search does. */
	@Test
	void preparesNamesInTheSameWayAsTheSearch() {
		String all = "ÀÁẢÃẠ ĂẰẮẲẴẶ ÂẦẤẨẪẬ ÈÉẺẼẸ ÊỀẾỂỄỆ ÌÍỈĨỊ ÒÓỎÕỌ ÔỒỐỔỖỘ ƠỜỚỞỠỢ ÙÚỦŨỤ ƯỪỨỬỮỰ ỲÝỶỸỴ Đ  đ";
		for (String name : List.of(all, all.toLowerCase())) {
			jdbc.sql("UPDATE customer SET name = :name WHERE id = :id").param("name", name).param("id", first).update();
			assertThat(jdbc.sql("SELECT name_search FROM customer WHERE id = :id").param("id", first)
					.query(String.class).single()).isEqualTo(Text.forSearch(name));
		}
	}

	@Test
	void showsTwentyCustomersOnAPage() throws Exception {
		jdbc.sql("INSERT INTO customer (name, created_at) SELECT 'Mẫu ' || n, now() FROM generate_series(1, 19) n")
				.update();
		list("").andExpect(jsonPath("$.customers").value(hasSize(20))).andExpect(jsonPath("$.total").value(21))
				.andExpect(jsonPath("$.pages").value(2));
		owner("{\"page\":2}").andExpect(jsonPath("$.customers[*].id").value(contains((int) first)));
		owner("{\"page\":3}").andExpect(status().isOk()).andExpect(jsonPath("$.customers").value(empty()));
		owner("{\"page\":0}").andExpect(status().isBadRequest());
	}

	@Test
	void showsOneCustomer() throws Exception {
		String body = open(first).andExpect(status().isOk())
				.andExpect(jsonPath("$.name").value("Nguyễn Thị Ánh"))
				.andExpect(jsonPath("$.phone").value("0900000123"))
				.andExpect(jsonPath("$.googleLinked").value(false))
				.andExpect(jsonPath("$.address").isEmpty())
				.andExpect(jsonPath("$.registeredAt").value("2026-01-01T00:00:00Z"))
				.andExpect(jsonPath("$.disabled").value(false))
				.andReturn().getResponse().getContentAsString();
		assertThat(body).doesNotContain(PASSWORD_HASH);

		jdbc.sql("UPDATE customer SET province = 'Đà Nẵng', ward = 'Phường Hải Châu', street = '12 Đường Mẫu'").update();
		body = open(second).andExpect(jsonPath("$.address.province").value("Đà Nẵng"))
				.andExpect(jsonPath("$.address.ward").value("Phường Hải Châu"))
				.andExpect(jsonPath("$.address.street").value("12 Đường Mẫu"))
				.andExpect(jsonPath("$.googleLinked").value(true))
				.andExpect(jsonPath("$.googleEmail").value("Thu.Do@example.com"))
				.andReturn().getResponse().getContentAsString();
		assertThat(body).doesNotContain(SUBJECT);
		open(0).andExpect(status().isNotFound());
	}

	@Test
	void findsOnlyTheOrdersOfOneCustomer() throws Exception {
		addOrder("AAAAAAA1", first);
		addOrder("AAAAAAA2", second);
		addOrder("AAAAAAA3", null);
		addOrder("AAAAAAA4", first);
		orders("\"customerId\":" + first).andExpect(jsonPath("$.orders[*].code").value(contains("AAAAAAA4", "AAAAAAA1")))
				.andExpect(jsonPath("$.total").value(2));
		orders("\"customerId\":" + first + ",\"q\":\"aaa1\"")
				.andExpect(jsonPath("$.orders[*].code").value(contains("AAAAAAA1")));
		orders("\"customerId\":null").andExpect(jsonPath("$.total").value(4));
	}

	@Test
	void keepsSearchesOutOfTheLogs(CapturedOutput output) throws Exception {
		list("0900000123");
		list("nguyen");
		open(first);
		assertThat(output).contains("POST /api/admin/customers/list 200", "GET /api/admin/customers/{id} 200")
				.doesNotContain("0900000123", "nguyen", "Nguyễn");
	}

	private long customer(String name, String phone, int day) {
		return jdbc.sql("""
				INSERT INTO customer (name, phone, password_hash, created_at)
				VALUES (:name, :phone, :hash, make_date(2026, 1, :day)) RETURNING id
				""").param("name", name).param("phone", phone).param("hash", phone == null ? null : PASSWORD_HASH)
				.param("day", day).query(Long.class).single();
	}

	private void addOrder(String code, Long customer) {
		jdbc.sql("""
				INSERT INTO orders (code, status, payment_status, payment_method, recipient_name, phone, province, ward,
				    street, delivery_fee, total, idempotency_key, browser_hash, customer_id, created_at)
				VALUES (:code, 'NEW', 'UNPAID', 'CASH_ON_DELIVERY', 'Mẫu', '0900000999', 'Hà Nội', 'Phường', '12 Đường Mẫu',
				    30000, 80000, gen_random_uuid(), 'hash', :customer, now())
				""").param("code", code).param("customer", customer).update();
	}

	private ResultActions list(String text) throws Exception {
		return owner("{\"q\":\"" + text + "\",\"page\":1}").andExpect(status().isOk());
	}

	private ResultActions owner(String json) throws Exception {
		return send("/api/admin/customers/list", json);
	}

	private ResultActions orders(String filter) throws Exception {
		return send("/api/admin/orders/search", "{" + filter + ",\"page\":1}").andExpect(status().isOk());
	}

	private ResultActions send(String address, String json) throws Exception {
		return mvc.perform(post(address).with(user("owner").roles("OWNER")).with(csrf())
				.contentType(MediaType.APPLICATION_JSON).content(json));
	}

	private ResultActions open(long id) throws Exception {
		return mvc.perform(get("/api/admin/customers/" + id).with(user("owner").roles("OWNER")));
	}
}
