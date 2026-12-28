package com.oldbook.customer;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.oldbook.IntegrationTest;
import jakarta.servlet.http.Cookie;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** An account opens with its phone number, email address or nickname. */
@IntegrationTest
@TestPropertySource(properties = { "MAIL_HOST=localhost", "MAIL_FROM=tiem@example.com",
		"STORE_URL=https://books.example.com/", "mail.check-every=PT1H" })
class SignInNameTest {

	private static final String PASSWORD = "sách cũ hay";

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	CustomerService customers;

	Cookie session;

	@BeforeEach
	void prepare() throws Exception {
		clear();
		session = register("0900000123", " Mau@Example.com ", " Mot.Sach ")
				.andExpect(status().isCreated()).andReturn().getResponse().getCookie("customer-access");
		verifyEmail("mau@example.com");
		jdbc.sql("DELETE FROM attempt").update();
	}

	@AfterEach
	void clear() {
		for (String table : List.of("attempt", "customer")) {
			jdbc.sql("DELETE FROM " + table).update();
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "0900000123", "+84 900.000.123", "mau@example.com", " MAU@example.COM ", "Mot.Sach",
			"mot.sach" })
	void opensTheAccountWithEachOfItsNames(String name) throws Exception {
		Cookie access = signIn(name, PASSWORD).andExpect(status().isOk()).andReturn().getResponse()
				.getCookie("customer-access");
		account(access).andExpect(content().json("""
				{"phone":"0900000123","email":"mau@example.com","nickname":"Mot.Sach"}"""));
	}

	@Test
	void refusesEveryWrongNameInTheSameWay() throws Exception {
		for (String name : List.of("0900000124", "other@example.com", "motsach", "Nguyễn Thị Mẫu", "%")) {
			signIn(name, PASSWORD).andExpect(status().isUnauthorized())
					.andExpect(jsonPath("$.code").value("SIGN_IN_FAILED"));
			jdbc.sql("DELETE FROM attempt").update();
		}
		signIn("mot.sach", "wrong password").andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("SIGN_IN_FAILED"));
		signIn(" ", PASSWORD).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("login"));
	}

	@Test
	void countsFailuresOfAllNamesTogether() throws Exception {
		List<String> names = List.of("0900000123", "mau@example.com", "mot.sach");
		for (int i = 0; i < 20; i++) {
			signIn(names.get(i % 3), "wrong password", "192.0.2." + i).andExpect(status().isUnauthorized());
		}
		for (String name : names) {
			signIn(name, PASSWORD, "192.0.2.100").andExpect(status().isTooManyRequests());
		}

		// The owner's help opens the account again under every name.
		String temporary = customers.createTemporaryPassword(id()).password();
		signIn("mot.sach", temporary, "192.0.2.101").andExpect(status().isOk());
	}

	@Test
	void countsFailuresOfANameWithoutAnAccountInTheSameWay() throws Exception {
		for (int i = 0; i < 20; i++) {
			signIn(i % 2 == 0 ? "nobody" : "Nobody", PASSWORD, "192.0.2." + i).andExpect(status().isUnauthorized());
		}
		signIn("nobody", PASSWORD, "192.0.2.100").andExpect(status().isTooManyRequests());
	}

	@ParameterizedTest
	@CsvSource({ "0900000123, , , phone, PHONE_TAKEN", "0900000456, , MOT.SACH, nickname, NICKNAME_TAKEN", "0900000456, no-address, , email, INVALID",
			"0900000456, 'a@example.com,b@example.com', , email, INVALID", "0900000456, , ab, nickname, LENGTH",
			"0900000456, , 0900000789, nickname, INVALID", "0900000456, , a@example.com, nickname, INVALID",
			"0900000456, , mọt sách, nickname, INVALID" })
	void refusesTakenAndUnsuitableNames(String phone, String email, String nickname, String field, String code)
			throws Exception {
		register(phone, email, nickname).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields", hasSize(1)))
				.andExpect(jsonPath("$.fields[0].field").value(field))
				.andExpect(jsonPath("$.fields[0].code").value(code));
		assertThat(jdbc.sql("SELECT count(*) FROM customer").query(Integer.class).single()).isEqualTo(1);
	}

	@Test
	void needsOnlyAPhoneNumber() throws Exception {
		register("0900000456", null, null).andExpect(status().isCreated());
		register("0900000789", "", " ").andExpect(status().isCreated());
	}

	@Test
	void refusesANameAsPassword() throws Exception {
		send(post("/api/customer/account"), """
				{"name":"Mẫu","phone":"0900000456","nickname":"NguyenMau","password":"nguyenmau"}""")
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields[0].code").value("TOO_COMMON"));
	}

	@Test
	void changesTheNamesWithTheCurrentPassword() throws Exception {
		changeNames("new@example.com", null, "wrong password").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("currentPassword"));
		signIn("mot.sach", PASSWORD).andExpect(status().isOk());

		changeNames("New@example.com", null, PASSWORD).andExpect(status().isNoContent());
		account(session).andExpect(jsonPath("$.email").value("mau@example.com"))
				.andExpect(jsonPath("$.pendingEmail").value("new@example.com"))
				.andExpect(jsonPath("$.nickname").isEmpty());
		verifyEmail("new@example.com");
		signIn("new@example.com", PASSWORD).andExpect(status().isOk());
		signIn("mot.sach", PASSWORD).andExpect(status().isUnauthorized());

		// Its own names are not taken.
		changeNames("new@example.com", "Khác", PASSWORD).andExpect(status().isBadRequest());
		changeNames("new@example.com", "khac", PASSWORD).andExpect(status().isNoContent());
		changeNames("new@example.com", "KHAC", PASSWORD).andExpect(status().isNoContent());
	}

	@Test
	void refusesNamesOfOthersAndLimitsHowManyCanBeTried() throws Exception {
		session = register("0900000456", null, null).andReturn().getResponse().getCookie("customer-access");
		for (int i = 0; i < 4; i++) {
			changeNames(null, "mot.sach", PASSWORD).andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.fields[0].code").value("NICKNAME_TAKEN"));
		}
		// The answer does not say that an address is taken. Only an email to it does, see EmailVerificationTest.
		changeNames("mau@example.com", null, PASSWORD).andExpect(status().isNoContent());
		changeNames(null, "MOT.sach", PASSWORD).andExpect(status().isBadRequest());
		changeNames(null, "mot.sach", PASSWORD).andExpect(status().isTooManyRequests());
	}

	@Test
	void understandsTheWebsiteBeforeNicknames() throws Exception {
		send(post("/api/customer/session"), "{\"phone\":\"0900000123\",\"password\":\"%s\"}".formatted(PASSWORD))
				.andExpect(status().isOk());
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void keepsNamesOutOfTheLogs(CapturedOutput output) throws Exception {
		signIn("secret-nickname", PASSWORD);
		register("0900000456", "mau@example.com", null);
		changeNames(null, "secret-nickname", PASSWORD);
		assertThat(output).doesNotContainIgnoringCase("secret-nickname").doesNotContain("mau@example.com");
	}

	private void verifyEmail(String email) {
		jdbc.sql("UPDATE customer SET account_email = :email, verified_email = :email WHERE phone = '0900000123'")
				.param("email", email).update();
		jdbc.sql("DELETE FROM email_verification").update();
	}

	private long id() {
		return jdbc.sql("SELECT id FROM customer").query(Long.class).single();
	}

	private ResultActions register(String phone, String email, String nickname) throws Exception {
		return send(post("/api/customer/account"), """
				{"name":"Nguyễn Thị Mẫu","phone":"%s","email":%s,"nickname":%s,"password":"%s"}"""
				.formatted(phone, text(email), text(nickname), PASSWORD));
	}

	private ResultActions changeNames(String email, String nickname, String password) throws Exception {
		return send(put("/api/customer/names").cookie(session), """
				{"email":%s,"nickname":%s,"currentPassword":"%s"}""".formatted(text(email), text(nickname), password));
	}

	private static String text(String value) {
		return value == null ? "null" : "\"" + value + "\"";
	}

	private ResultActions signIn(String name, String password) throws Exception {
		return signIn(name, password, "192.0.2.200");
	}

	private ResultActions signIn(String name, String password, String visitor) throws Exception {
		return send(post("/api/customer/session").with(request -> {
			request.setRemoteAddr(visitor);
			return request;
		}), "{\"login\":\"%s\",\"password\":\"%s\"}".formatted(name, password));
	}

	private ResultActions account(Cookie access) throws Exception {
		return mvc.perform(get("/api/customer/account").cookie(access)).andExpect(status().isOk());
	}

	private ResultActions send(MockHttpServletRequestBuilder request, String json) throws Exception {
		return mvc.perform(request.with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json));
	}
}
