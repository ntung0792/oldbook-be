package com.oldbook.customer;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import com.oldbook.IntegrationTest;
import com.oldbook.owner.OwnerService;
import jakarta.servlet.http.Cookie;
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

@IntegrationTest
class CustomerAccountTest {

	static final String PHONE = "0900000123";
	static final String PASSWORD = "sách cũ hay";

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	OwnerService owners;

	@BeforeEach
	void prepare() {
		for (String table : List.of("attempt", "customer")) {
			jdbc.sql("DELETE FROM " + table).update();
		}
	}

	@Test
	void registersAndSignsIn() throws Exception {
		Cookie session = session(register(" Nguyễn Thị Mẫu ", "+84 900.000.123", PASSWORD)
				.andExpect(status().isCreated())
				.andExpect(content().json("{\"signedIn\":true}")));
		assertThat(session.isHttpOnly()).isTrue();
		assertThat(session.getSecure()).isTrue();
		assertThat(session.getAttribute("SameSite")).isEqualToIgnoringCase("strict");
		expectSignedIn(session, true);

		assertThat(jdbc.sql("SELECT name || '/' || phone FROM customer").query(String.class).single())
				.isEqualTo("Nguyễn Thị Mẫu/" + PHONE);
		assertThat(jdbc.sql("SELECT password_hash FROM customer").query(String.class).single())
				.startsWith("$2").doesNotContain(PASSWORD);
	}

	@Test
	void signsInAndOut() throws Exception {
		register("Mẫu", PHONE, PASSWORD);
		Cookie here = session(signIn("0900 000 123", PASSWORD).andExpect(status().isOk()));
		Cookie elsewhere = session(signIn(PHONE, PASSWORD).andExpect(status().isOk()));

		mvc.perform(delete("/api/customer/session").cookie(here).with(csrf())).andExpect(status().isNoContent());
		expectSignedIn(here, false);
		expectSignedIn(elsewhere, true);
	}

	@Test
	void answersGuestsWithoutAnError() throws Exception {
		mvc.perform(get("/api/customer/session")).andExpect(status().isOk())
				.andExpect(content().json("{\"signedIn\":false}"));
		mvc.perform(delete("/api/customer/session").with(csrf())).andExpect(status().isNoContent());
	}

	@Test
	void givesNothingToATokenWithoutAnAccount() throws Exception {
		Cookie session = session(register("Mẫu", PHONE, PASSWORD));
		jdbc.sql("DELETE FROM customer").update();
		mvc.perform(get("/api/customer/account").cookie(session)).andExpect(status().isUnauthorized());
	}

	@Test
	void doesNotTakeTheOwnerForACustomer() throws Exception {
		owners.setOwner("chutiem", "a long password");
		Cookie owner = signInAsOwner().andExpect(status().isOk()).andReturn().getResponse().getCookie("owner-access");
		Cookie copied = new Cookie("customer-access", owner.getValue());
		expectSignedIn(copied, false);
		mvc.perform(get("/api/customer/anything").cookie(copied)).andExpect(status().isUnauthorized());
	}

	@Test
	void keepsOtherCustomerAddressesForCustomers() throws Exception {
		mvc.perform(get("/api/customer/anything")).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("SIGN_IN_REQUIRED"));
		mvc.perform(get("/api/customer/anything").cookie(session(register("Mẫu", PHONE, PASSWORD))))
				.andExpect(status().isNotFound());
	}

	@Test
	void refusesChangesFromOtherSites() throws Exception {
		mvc.perform(post("/api/customer/account").contentType(MediaType.APPLICATION_JSON)
				.content(registration("Mẫu", PHONE, PASSWORD))).andExpect(status().isForbidden());
		assertThat(customers()).isZero();
	}

	@ParameterizedTest
	@CsvSource({ "N, 0900000123, sách cũ hay, name, LENGTH", "' ', 0900000123, sách cũ hay, name, REQUIRED",
			"Mẫu, 0200000123, sách cũ hay, phone, INVALID", "Mẫu, '', sách cũ hay, phone, REQUIRED",
			"Mẫu, 0900000123, '', password, REQUIRED", "Mẫu, 0900000123, 7 chars, password, LENGTH",
			"Mẫu, 0900000123, 0900000123, password, TOO_COMMON",
			"Mẫu, 0900000123, +84 900 000 123, password, TOO_COMMON",
			"Mẫu, 0900000123, 12345678, password, TOO_COMMON", "Mẫu, 0900000123, MatKhau123, password, TOO_COMMON",
			"Mẫu, 0900000123, zzzzzzzzzz, password, TOO_COMMON" })
	void refusesUnsuitableDetails(String name, String phone, String password, String field, String code)
			throws Exception {
		register(name, phone, password).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields.length()").value(1))
				.andExpect(jsonPath("$.fields[0].field").value(field))
				.andExpect(jsonPath("$.fields[0].code").value(code));
		assertThat(customers() + attempts()).isZero();
	}

	@Test
	void limitsPasswordsToWhatBCryptReads() throws Exception {
		register("Mẫu", PHONE, "ệa".repeat(18)).andExpect(status().isCreated());
		register("Mẫu", "0900000124", "ệa".repeat(18) + "b").andExpect(jsonPath("$.fields[0].code").value("LENGTH"));
	}

	@Test
	void allowsOneAccountForEachPhoneNumber() throws Exception {
		register("Mẫu", PHONE, PASSWORD);
		register("Người khác", "0900.000.123", "another password").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("phone"))
				.andExpect(jsonPath("$.fields[0].code").value("PHONE_TAKEN"));
		signIn(PHONE, PASSWORD).andExpect(status().isOk());
	}

	@Test
	void createsOneAccountWhenRegistrationsArriveTogether() throws Exception {
		assertThat(together(4, () -> register("Mẫu", PHONE, PASSWORD)))
				.containsExactlyInAnyOrder(201, 400, 400, 400);
		assertThat(customers()).isEqualTo(1);
	}

	@Test
	void givesTheSameAnswerForAnUnknownNumberAndAWrongPassword() throws Exception {
		register("Mẫu", PHONE, PASSWORD);
		for (ResultActions answer : List.of(signIn("0900000999", PASSWORD), signIn(PHONE, "wrong password"),
				signIn("no number", PASSWORD), signIn("0900000999", "nobody"))) {
			answer.andExpect(status().isUnauthorized())
					.andExpect(content().json("{\"code\":\"SIGN_IN_FAILED\",\"fields\":[]}"));
		}
	}

	@Test
	void blocksAVisitorAfterFiveFailures() throws Exception {
		register("Mẫu", PHONE, PASSWORD);
		for (int i = 0; i < 5; i++) {
			signIn("090000099" + i, "wrong password").andExpect(status().isUnauthorized());
		}
		expectBlocked(signIn(PHONE, PASSWORD));
		signIn(PHONE, PASSWORD, "203.0.113.7").andExpect(status().isOk());

		moveAttemptsBack(Duration.ofMinutes(15));
		signIn(PHONE, PASSWORD).andExpect(status().isOk());
	}

	@Test
	void doesNotCountABlockedVisitorAgainstThePhoneNumber() throws Exception {
		for (int i = 0; i < 25; i++) {
			signIn(PHONE, "wrong password");
		}
		assertThat(attempts()).isEqualTo(10);
	}

	/** The answer must not tell whether the number has an account. */
	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void pausesAPhoneNumberAfterTwentyFailuresFromAnywhere(boolean exists) throws Exception {
		if (exists) {
			register("Mẫu", PHONE, PASSWORD);
		}
		for (int i = 0; i < 20; i++) {
			signIn(PHONE, "wrong password", "203.0.113." + i).andExpect(status().isUnauthorized());
		}
		expectBlocked(signIn(PHONE, PASSWORD, "203.0.113.100"));
		signIn("0900000999", PASSWORD, "203.0.113.101").andExpect(status().isUnauthorized());

		moveAttemptsBack(Duration.ofMinutes(59));
		expectBlocked(signIn(PHONE, PASSWORD, "203.0.113.102"));
		moveAttemptsBack(Duration.ofMinutes(1));
		signIn(PHONE, PASSWORD, "203.0.113.103").andExpect(exists ? status().isOk() : status().isUnauthorized());
	}

	@Test
	void doesNotCountSuccessfulSignIns() throws Exception {
		register("Mẫu", PHONE, PASSWORD);
		for (int i = 0; i < 6; i++) {
			signIn(PHONE, PASSWORD).andExpect(status().isOk());
		}
	}

	@Test
	void limitsRegistrationsToFiveAnHour() throws Exception {
		register("Mẫu", PHONE, PASSWORD).andExpect(status().isCreated());
		for (int i = 0; i < 4; i++) {
			register("Mẫu", PHONE, PASSWORD).andExpect(status().isBadRequest());
		}
		expectBlocked(register("Mẫu", "0900000124", PASSWORD));
		signIn(PHONE, PASSWORD).andExpect(status().isOk());

		moveAttemptsBack(Duration.ofMinutes(59));
		expectBlocked(register("Mẫu", "0900000124", PASSWORD));
		moveAttemptsBack(Duration.ofMinutes(1));
		register("Mẫu", "0900000124", PASSWORD).andExpect(status().isCreated());
	}

	@Test
	void keepsTheRegistrationLimitWhenRequestsArriveTogether() throws Exception {
		assertThat(together(8, () -> register("Mẫu", PHONE, PASSWORD)))
				.filteredOn(status -> status == 429).hasSize(3);
	}

	@Test
	void doesNotAffectTheOwnerOrOrderLookup() throws Exception {
		owners.setOwner("chutiem", "a long password");
		for (int i = 0; i < 6; i++) {
			signIn(PHONE, "wrong password");
			register("Mẫu", PHONE, PASSWORD);
		}
		expectBlocked(signIn(PHONE, PASSWORD));
		signInAsOwner().andExpect(status().isOk());
		mvc.perform(post("/api/orders/lookup").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"code\":\"ABCDEFGH\",\"phone\":\"" + PHONE + "\"}"))
				.andExpect(status().isNotFound());
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void keepsPersonalDetailsOutOfLogsAndAttempts(CapturedOutput output) throws Exception {
		register("Tên Bí Mật", PHONE, PASSWORD);
		register("Tên Bí Mật", PHONE, PASSWORD);
		signIn(PHONE, "wrong password");
		assertThat(output).contains("POST /api/customer/account 201", "POST /api/customer/session 401")
				.doesNotContain("Bí Mật", PHONE, PASSWORD, "wrong password");
		assertThat(jdbc.sql("SELECT visitor_id FROM attempt").query(String.class).list())
				.hasSize(4).allSatisfy(value -> assertThat(value).hasSize(64).doesNotContain(PHONE));
	}

	/** Emails are off in this test, so nobody could verify an address or get a link. */
	@Test
	void offersNothingThatNeedsAnEmail() throws Exception {
		Cookie customer = session(register("Nguyễn Thị Mẫu", "0900000123", "sách cũ hay"));
		for (String[] request : new String[][] { { "/api/customer/password-reset", "{\"login\":\"0900000123\"}" },
				{ "/api/customer/email-verification", "{}" } }) {
			mvc.perform(post(request[0]).with(csrf()).cookie(customer).contentType(MediaType.APPLICATION_JSON)
					.content(request[1])).andExpect(status().isNotFound());
		}
		mvc.perform(put("/api/customer/names").with(csrf()).cookie(customer).contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"a@example.com\",\"currentPassword\":\"sách cũ hay\"}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields[0].code").value("UNAVAILABLE"));
		mvc.perform(post("/api/customer/account").with(csrf()).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Mẫu","phone":"0900000456","email":"a@example.com","password":"sách cũ hay"}"""))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields[0].code").value("UNAVAILABLE"));
		assertThat(customers()).isEqualTo(1);
	}

	private static String registration(String name, String phone, String password) {
		return "{\"name\":\"%s\",\"phone\":\"%s\",\"password\":\"%s\"}".formatted(name, phone, password);
	}

	private ResultActions register(String name, String phone, String password) throws Exception {
		return mvc.perform(post("/api/customer/account").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content(registration(name, phone, password)));
	}

	private ResultActions signIn(String phone, String password) throws Exception {
		return signIn(phone, password, "127.0.0.1");
	}

	private ResultActions signIn(String phone, String password, String address) throws Exception {
		return mvc.perform(post("/api/customer/session").with(csrf()).with(request -> {
			request.setRemoteAddr(address);
			return request;
		}).contentType(MediaType.APPLICATION_JSON)
				.content("{\"phone\":\"%s\",\"password\":\"%s\"}".formatted(phone, password)));
	}

	private ResultActions signInAsOwner() throws Exception {
		return mvc.perform(post("/api/admin/session").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"username\":\"chutiem\",\"password\":\"a long password\"}"));
	}

	private static Cookie session(ResultActions answer) {
		return answer.andReturn().getResponse().getCookie("customer-access");
	}

	private void expectSignedIn(Cookie session, boolean signedIn) throws Exception {
		mvc.perform(get("/api/customer/session").cookie(session)).andExpect(status().isOk())
				.andExpect(jsonPath("$.signedIn").value(signedIn));
	}

	private static void expectBlocked(ResultActions answer) throws Exception {
		answer.andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("TOO_MANY_ATTEMPTS"));
	}

	private static List<Integer> together(int number, Callable<ResultActions> request) throws Exception {
		List<Callable<Integer>> requests = IntStream.range(0, number)
				.<Callable<Integer>>mapToObj(i -> () -> request.call().andReturn().getResponse().getStatus())
				.toList();
		try (var threads = Executors.newFixedThreadPool(number)) {
			return threads.invokeAll(requests).stream().map(future -> future.resultNow()).toList();
		}
	}

	private void moveAttemptsBack(Duration time) {
		jdbc.sql("UPDATE attempt SET created_at = created_at - make_interval(secs => :secs)")
				.param("secs", time.toSeconds()).update();
	}

	private int customers() {
		return jdbc.sql("SELECT count(*) FROM customer").query(Integer.class).single();
	}

	private int attempts() {
		return jdbc.sql("SELECT count(*) FROM attempt").query(Integer.class).single();
	}
}
