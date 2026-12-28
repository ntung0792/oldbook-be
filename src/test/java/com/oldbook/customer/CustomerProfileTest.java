package com.oldbook.customer;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.oldbook.IntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Two customers use the store. Everything one of them does must leave the other alone. */
@IntegrationTest
class CustomerProfileTest {

	static final String PHONE = "0900000123";
	static final String OTHER_PHONE = "0900000456";
	static final String PASSWORD = "sách cũ hay";
	static final String ADDRESS = "{\"province\":\"Hà Nội\",\"ward\":\" Phường Mẫu \",\"street\":\"12 Đường Mẫu\"}";

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	Cookie session;
	Cookie other;

	@BeforeEach
	void prepare() throws Exception {
		clear();
		session = register("Mẫu", PHONE);
		other = register("Người khác", OTHER_PHONE);
		jdbc.sql("DELETE FROM attempt").update();
	}

	@AfterEach
	void clear() {
		for (String table : List.of("orders", "attempt", "customer")) {
			jdbc.sql("DELETE FROM " + table).update();
		}
	}

	@Test
	void savesNameAndAddress() throws Exception {
		expectAccount(session, "{\"name\":\"Mẫu\",\"phone\":\"0900000123\",\"address\":null}");
		String expected = "{\"name\":\"Nguyễn Mẫu\",\"phone\":\"0900000123\","
				+ "\"address\":{\"province\":\"Hà Nội\",\"ward\":\"Phường Mẫu\",\"street\":\"12 Đường Mẫu\"}}";
		send("PUT", "/account", session, "{\"name\":\" Nguyễn Mẫu \",\"address\":" + ADDRESS + "}")
				.andExpect(status().isOk()).andExpect(content().json(expected));
		expectAccount(session, expected);
		expectOtherCustomerUnchanged();

		send("PUT", "/account", session, "{\"name\":\"Mẫu\"}").andExpect(status().isOk());
		expectAccount(session, "{\"name\":\"Mẫu\",\"phone\":\"0900000123\",\"address\":null}");
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { "\"name\":\"N\" | name | LENGTH", "\"address\":null | name | REQUIRED",
			"\"name\":\"Mẫu\",\"address\":{\"ward\":\"Phường\",\"street\":\"12 Đường\"} | address.province | REQUIRED",
			"\"name\":\"Mẫu\",\"address\":{\"province\":\"Hà Nội\",\"street\":\"12 Đường\"} | address.ward | REQUIRED",
			"\"name\":\"Mẫu\",\"address\":{\"province\":\"Hà Nội\",\"ward\":\"Phường\",\"street\":\" \"} "
					+ "| address.street | REQUIRED",
			"\"name\":\"Mẫu\",\"address\":{\"province\":\"Hà Nội\",\"ward\":\"Phường\",\"street\":\"12\"} "
					+ "| address.street | LENGTH" })
	void savesACompleteAddressOrNone(String fields, String field, String code) throws Exception {
		send("PUT", "/account", session, "{" + fields + "}").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields.length()").value(1))
				.andExpect(jsonPath("$.fields[0].field").value(field))
				.andExpect(jsonPath("$.fields[0].code").value(code));
		expectAccount(session, "{\"name\":\"Mẫu\",\"address\":null}");
	}

	@Test
	void ignoresAContactNumberBesideTheNumberToSignInWith() throws Exception {
		send("PUT", "/account", session, "{\"name\":\"Mẫu\",\"contactPhone\":\"0900000789\"}").andExpect(status().isOk());
		expectAccount(session, "{\"phone\":\"0900000123\",\"contactPhone\":null}");
	}

	@Test
	void changesThePhoneNumber() throws Exception {
		changePhone("+84 900 000 789", PASSWORD).andExpect(status().isNoContent());
		expectAccount(session, "{\"phone\":\"0900000789\"}");
		signIn(PHONE, PASSWORD).andExpect(status().isUnauthorized());
		signIn("0900000789", PASSWORD).andExpect(status().isOk());
		// Saving the same number again is no conflict with the customer's own account.
		changePhone("0900000789", PASSWORD).andExpect(status().isNoContent());
		changePhone("12345", PASSWORD).andExpect(jsonPath("$.fields[0].code").value("INVALID"));
	}

	@Test
	void refusesATakenPhoneNumberAndLimitsHowManyCanBeTried() throws Exception {
		for (int i = 0; i < 5; i++) {
			changePhone(OTHER_PHONE, PASSWORD).andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.fields[0].field").value("phone"))
					.andExpect(jsonPath("$.fields[0].code").value("PHONE_TAKEN"));
		}
		changePhone("0900000789", PASSWORD).andExpect(status().isTooManyRequests());
		expectAccount(session, "{\"phone\":\"0900000123\"}");
		expectOtherCustomerUnchanged();
	}

	@Test
	void changesThePasswordAndSignsOutOtherSessionsOfThisCustomerOnly() throws Exception {
		Cookie elsewhere = cookie(signIn(PHONE, PASSWORD));
		Cookie here = cookie(changePassword(PASSWORD, "another password").andExpect(status().isNoContent()));

		expectAccount(here, "{\"phone\":\"0900000123\"}");
		expectSignedOut(session);
		expectSignedOut(elsewhere);
		expectOtherCustomerUnchanged();
		signIn(PHONE, PASSWORD).andExpect(status().isUnauthorized());
		signIn(PHONE, "another password").andExpect(status().isOk());
	}

	@Test
	void refusesAnUnsuitableNewPassword() throws Exception {
		changePassword(PASSWORD, "7 chars").andExpect(jsonPath("$.fields[0].field").value("newPassword"))
				.andExpect(jsonPath("$.fields[0].code").value("LENGTH"));
		changePassword(PASSWORD, "0900 000 123").andExpect(jsonPath("$.fields[0].code").value("TOO_COMMON"));
		signIn(PHONE, PASSWORD).andExpect(status().isOk());
	}

	@Test
	void changesNothingWithAWrongPasswordAndCountsIt() throws Exception {
		List<ResultActions> refused = List.of(changePhone("0900000789", "wrong"), changePassword("wrong", "new password"),
				delete("wrong"), delete("wrong"), delete("wrong"));
		for (ResultActions answer : refused) {
			answer.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.fields[0].field").value("currentPassword"))
					.andExpect(jsonPath("$.fields[0].code").value("INCORRECT"));
		}
		delete(PASSWORD).andExpect(status().isTooManyRequests());
		signIn(PHONE, PASSWORD).andExpect(status().isTooManyRequests());
		expectAccount(session, "{\"name\":\"Mẫu\",\"phone\":\"0900000123\"}");
	}

	@Test
	void deletesTheAccountButKeepsItsOrders() throws Exception {
		Cookie elsewhere = cookie(signIn(PHONE, PASSWORD));
		addOrder("MINE2345", PHONE);
		addOrder("THEIRS23", OTHER_PHONE);
		String before = orders();

		delete(PASSWORD).andExpect(status().isNoContent());

		expectSignedOut(session);
		expectSignedOut(elsewhere);
		signIn(PHONE, PASSWORD).andExpect(status().isUnauthorized());
		assertThat(orders()).isEqualTo(before);
		assertThat(jdbc.sql("SELECT code FROM orders WHERE customer_id IS NULL").query(String.class).list())
				.containsExactly("MINE2345");
		mvc.perform(post("/api/orders/lookup").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"code\":\"MINE2345\",\"phone\":\"" + PHONE + "\"}")).andExpect(status().isOk());
		expectOtherCustomerUnchanged();
		register("Mẫu", PHONE);
	}

	@Test
	void changesNoExistingOrder() throws Exception {
		addOrder("MINE2345", PHONE);
		String before = orders();
		send("PUT", "/account", session, "{\"name\":\"Tên mới\",\"address\":" + ADDRESS + "}")
				.andExpect(status().isOk());
		changePhone("0900000789", PASSWORD).andExpect(status().isNoContent());
		assertThat(orders()).isEqualTo(before);
	}

	@Test
	void refusesASessionWhoseAccountNoLongerExists() throws Exception {
		jdbc.sql("DELETE FROM customer WHERE phone = :phone").param("phone", PHONE).update();
		expectSignedOut(session);
		changePassword(PASSWORD, "another password").andExpect(status().isUnauthorized());
	}

	private Cookie register(String name, String phone) throws Exception {
		return cookie(mvc.perform(post("/api/customer/account").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"%s\",\"phone\":\"%s\",\"password\":\"%s\"}".formatted(name, phone, PASSWORD)))
				.andExpect(status().isCreated()));
	}

	private ResultActions signIn(String phone, String password) throws Exception {
		return mvc.perform(post("/api/customer/session").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"phone\":\"%s\",\"password\":\"%s\"}".formatted(phone, password)));
	}

	private ResultActions changePhone(String phone, String password) throws Exception {
		return send("PUT", "/phone", session,
				"{\"phone\":\"%s\",\"currentPassword\":\"%s\"}".formatted(phone, password));
	}

	private ResultActions changePassword(String current, String replacement) throws Exception {
		return send("PUT", "/password", session,
				"{\"currentPassword\":\"%s\",\"newPassword\":\"%s\"}".formatted(current, replacement));
	}

	private ResultActions delete(String password) throws Exception {
		return send("POST", "/account/deletion", session, "{\"currentPassword\":\"%s\"}".formatted(password));
	}

	private ResultActions send(String method, String address, Cookie session, String json) throws Exception {
		return mvc.perform(request(HttpMethod.valueOf(method), "/api/customer" + address).cookie(session).with(csrf())
				.contentType(MediaType.APPLICATION_JSON).content(json));
	}

	private static Cookie cookie(ResultActions answer) {
		return answer.andReturn().getResponse().getCookie("customer-access");
	}

	private void expectAccount(Cookie session, String json) throws Exception {
		mvc.perform(get("/api/customer/account").cookie(session)).andExpect(status().isOk())
				.andExpect(content().json(json));
	}

	private void expectOtherCustomerUnchanged() throws Exception {
		expectAccount(other, "{\"name\":\"Người khác\",\"phone\":\"0900000456\",\"address\":null}");
	}

	private void expectSignedOut(Cookie session) throws Exception {
		mvc.perform(get("/api/customer/account").cookie(session)).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("SIGN_IN_REQUIRED"));
	}

	/** An order of the customer with this phone number. */
	private void addOrder(String code, String phone) {
		jdbc.sql("""
				INSERT INTO orders (code, status, payment_status, payment_method, recipient_name, phone, province, ward,
				    street, delivery_fee, total, idempotency_key, browser_hash, created_at, customer_id)
				SELECT :code, 'NEW', 'UNPAID', 'CASH_ON_DELIVERY', name, phone, 'Hà Nội', 'Phường Mẫu', '12 Đường Mẫu',
				    30000, 80000, gen_random_uuid(), 'hash', now(), id
				FROM customer WHERE phone = :phone
				""").param("code", code).param("phone", phone).update();
	}

	private String orders() {
		return jdbc.sql("SELECT string_agg((to_jsonb(o) - 'customer_id')::text, ';' ORDER BY code) FROM orders o")
				.query(String.class).single();
	}
}
