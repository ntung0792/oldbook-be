package com.oldbook.customer;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

import com.jayway.jsonpath.JsonPath;
import com.oldbook.IntegrationTest;
import com.oldbook.common.ApiException;
import com.oldbook.owner.OwnerService;
import com.oldbook.signin.CurrentLogin;
import com.oldbook.signin.Person;
import com.oldbook.signin.Role;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The owner helps a customer who forgot the password, without learning the password the customer uses later. */
@IntegrationTest
class TemporaryPasswordTest {

	static final String PHONE = "0900000123";
	static final String OTHER_PHONE = "0900000456";
	static final String PASSWORD = "sách cũ hay";
	static final String NEW_PASSWORD = "another password";

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	OwnerService owners;

	@Autowired
	CustomerService customers;

	Cookie owner;
	Cookie session;
	Cookie other;

	@BeforeEach
	void prepare() throws Exception {
		clear();
		owners.setOwner("chutiem", "a long password");
		owner = send(post("/api/admin/session"), null, "{\"username\":\"chutiem\",\"password\":\"a long password\"}")
				.andExpect(status().isOk()).andReturn().getResponse().getCookie("owner-access");
		session = register("Mẫu", PHONE);
		other = register("Người khác", OTHER_PHONE);
		jdbc.sql("DELETE FROM attempt").update();
	}

	@AfterEach
	void clear() {
		for (String table : List.of("attempt", "customer")) {
			jdbc.sql("DELETE FROM " + table).update();
		}
	}

	@Test
	void findsAnAccountByItsCompletePhoneNumberOnly() throws Exception {
		search("+84 900.000.123").andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(6))
				.andExpect(jsonPath("$.id").value(id(PHONE)))
				.andExpect(jsonPath("$.name").value("Mẫu"))
				.andExpect(jsonPath("$.phone").value(PHONE))
				.andExpect(jsonPath("$.registeredAt").isNotEmpty());
		for (String phone : List.of("090000012", "0900000", "%", "0900000999", "Mẫu")) {
			search(phone).andExpect(status().isNotFound());
		}
		search(" ").andExpect(status().isBadRequest());
	}

	@Test
	void isForTheOwnerOnly() throws Exception {
		String create = "/api/admin/customers/" + id(PHONE) + "/temporary-password";
		for (Cookie cookie : List.of(session, new Cookie("owner-access", session.getValue()))) {
			send(post("/api/admin/customers/search"), cookie, "{\"phone\":\"" + PHONE + "\"}")
					.andExpect(status().isUnauthorized());
			send(post(create), cookie, "").andExpect(status().isUnauthorized());
		}
		signIn(PASSWORD).andExpect(status().isOk());
	}

	@Test
	void createsARandomPasswordThatOnlyTheAnswerContains() throws Exception {
		ResultActions answer = create().andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
		String password = password(answer);
		assertThat(password).matches("([A-HJKMNP-Z2-9]{4}-){2}[A-HJKMNP-Z2-9]{4}").isNotEqualTo(password(create()));
		Instant validUntil = Instant.parse(JsonPath.read(body(answer), "$.validUntil"));
		assertThat(Duration.between(Instant.now(), validUntil)).isBetween(Duration.ofHours(23), Duration.ofHours(24));
		assertThat(answer.andReturn().getResponse().getHeader("Cache-Control")).contains("no-store");
		assertThat(jdbc.sql("SELECT password_hash FROM customer WHERE phone = '" + PHONE + "'").query(String.class)
				.single()).startsWith("$2");
	}

	@Test
	void refusesAnUnknownCustomer() throws Exception {
		send(post("/api/admin/customers/0/temporary-password"), owner, "").andExpect(status().isNotFound());
	}

	@Test
	void stopsTheOldPasswordAndEveryOpenSessionOfThisCustomerOnly() throws Exception {
		Cookie elsewhere = customerCookie(signIn(PASSWORD));
		String password = password(create());

		expectSession(session, false, false);
		expectSession(elsewhere, false, false);
		expectSession(other, true, false);
		signIn(PASSWORD).andExpect(jsonPath("$.code").value("SIGN_IN_FAILED"));
		signIn(password).andExpect(status().isOk());
	}

	@Test
	void replacesAnEarlierTemporaryPassword() throws Exception {
		String first = password(create());
		Cookie firstSession = customerCookie(signIn(first));
		String second = password(create());

		expectSession(firstSession, false, false);
		signIn(first).andExpect(jsonPath("$.code").value("SIGN_IN_FAILED"));
		signIn(second).andExpect(status().isOk());
	}

	@Test
	void endsThePauseForThisPhoneNumberOnly() throws Exception {
		for (int i = 0; i < 20; i++) {
			signIn(PHONE, "wrong password", "203.0.113." + i);
			signIn(OTHER_PHONE, "wrong password", "198.51.100." + i);
		}
		signIn(PHONE, PASSWORD, "203.0.113.100").andExpect(status().isTooManyRequests());
		String password = password(create());
		signIn(PHONE, password, "203.0.113.101").andExpect(status().isOk());
		signIn(OTHER_PHONE, PASSWORD, "203.0.113.102").andExpect(status().isTooManyRequests());
	}

	@Test
	void acceptsWhatACustomerTypesAfterHearingIt() throws Exception {
		String password = password(create());
		signIn(password.toLowerCase(Locale.ROOT).replace('-', ' ')).andExpect(status().isOk());
		signIn(password.replace("-", "")).andExpect(status().isOk());
	}

	@Test
	void allowsOnlyANewPasswordOrSigningOut() throws Exception {
		ResultActions answer = signIn(password(create())).andExpect(status().isOk())
				.andExpect(content().json("{\"signedIn\":true,\"newPasswordRequired\":true}"));
		Cookie limited = customerCookie(answer);
		expectSession(limited, true, true);

		for (MockHttpServletRequestBuilder request : List.of(get("/api/customer/account"), put("/api/customer/account"),
				put("/api/customer/phone"), post("/api/customer/account/deletion"), get("/api/customer/orders"))) {
			send(request, limited, "{}").andExpect(status().isUnauthorized())
					.andExpect(jsonPath("$.code").value("SIGN_IN_REQUIRED"));
		}
		// What orders for the account ask for.
		assertThatThrownBy(() -> CurrentLogin.customerId(
				new CurrentLogin(1, Person.customer(id(PHONE)), Role.PASSWORD_CHANGE)))
				.isInstanceOf(ApiException.class).hasMessage("SIGN_IN_REQUIRED");

		send(delete("/api/customer/session"), limited, "").andExpect(status().isNoContent());
		expectSession(limited, false, false);
	}

	@Test
	void opensTheAccountAgainWithANewPassword() throws Exception {
		String password = password(create());
		Cookie limited = customerCookie(signIn(password));
		Cookie elsewhere = customerCookie(signIn(password));

		Cookie normal = customerCookie(setPassword(limited, NEW_PASSWORD).andExpect(status().isNoContent()));
		assertThat(normal.getValue()).isNotEqualTo(limited.getValue());
		expectSession(normal, true, false);
		send(get("/api/customer/account"), normal, "").andExpect(status().isOk());
		expectSession(limited, false, false);
		expectSession(elsewhere, false, false);
		signIn(password).andExpect(status().isUnauthorized());
		signIn(NEW_PASSWORD).andExpect(content().json("{\"newPasswordRequired\":false}"));
	}

	@Test
	void keepsTheRulesForPasswords() throws Exception {
		String password = password(create());
		Cookie limited = customerCookie(signIn(password));
		setPassword(limited, "7 chars").andExpect(jsonPath("$.fields[0].code").value("LENGTH"));
		// The owner knows the temporary password, so it cannot become the new one.
		for (String tooCommon : List.of("12345678", PHONE, password, password.toLowerCase(Locale.ROOT))) {
			setPassword(limited, tooCommon).andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.fields[0].field").value("newPassword"))
					.andExpect(jsonPath("$.fields[0].code").value("TOO_COMMON"));
		}
		expectSession(limited, true, true);
	}

	@Test
	void stillAsksOtherCustomersForTheirCurrentPassword() throws Exception {
		for (String current : List.of("", "\"currentPassword\":\" \",")) {
			send(put("/api/customer/password"), other, "{" + current + "\"newPassword\":\"" + NEW_PASSWORD + "\"}")
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.fields[0].field").value("currentPassword"))
					.andExpect(jsonPath("$.fields[0].code").value("REQUIRED"));
		}
	}

	@Test
	void expiresAfterADayAndSaysSoOnlyToSomeoneWhoKnowsIt() throws Exception {
		String password = password(create());
		Cookie limited = customerCookie(signIn(password));
		expire("1 second");
		signIn(password).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("TEMPORARY_PASSWORD_EXPIRED"));
		for (String wrong : List.of("AAAA-AAAA-AAAA", PASSWORD)) {
			signIn(wrong).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("SIGN_IN_FAILED"));
		}
		setPassword(limited, NEW_PASSWORD).andExpect(status().isUnauthorized());

		signIn(password(create())).andExpect(status().isOk());
	}

	/** Someone's old password was checked just before the owner created the temporary one. */
	@Test
	void isNotOverwrittenByAPasswordChangeThatWasAlreadyRunning() throws Exception {
		String password = password(create());
		assertThatThrownBy(() -> customers.changePassword(id(PHONE), NEW_PASSWORD))
				.isInstanceOf(ApiException.class).hasMessage("SIGN_IN_REQUIRED");
		signIn(password).andExpect(status().isOk());
	}

	/** Someone signed in with the old password at the moment the owner created the temporary one. */
	@Test
	void refusesASignInThatWasAlreadyRunning() throws Exception {
		CustomerService.Checked checked = customers.checkSignIn(customers.find(SignInName.of(PHONE)), PASSWORD);
		create();
		assertThatThrownBy(() -> customers.confirm(checked))
				.isInstanceOf(ApiException.class).hasMessage("SIGN_IN_FAILED");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void keepsEverythingPersonalOutOfTheLogs(CapturedOutput output) throws Exception {
		search(PHONE);
		String password = password(create());
		setPassword(customerCookie(signIn(password)), NEW_PASSWORD);
		assertThat(output).contains("POST /api/admin/customers/{id}/temporary-password 200")
				.doesNotContain(password, PHONE, "Mẫu", NEW_PASSWORD);
	}

	private void expire(String ago) {
		jdbc.sql("UPDATE customer SET temporary_until = now() - CAST(:ago AS interval) WHERE phone = :phone")
				.param("ago", ago).param("phone", PHONE).update();
	}

	private long id(String phone) {
		return jdbc.sql("SELECT id FROM customer WHERE phone = :phone").param("phone", phone).query(Long.class).single();
	}

	private ResultActions search(String phone) throws Exception {
		return send(post("/api/admin/customers/search"), owner, "{\"phone\":\"" + phone + "\"}");
	}

	private ResultActions create() throws Exception {
		return send(post("/api/admin/customers/" + id(PHONE) + "/temporary-password"), owner, "");
	}

	private static String password(ResultActions answer) throws Exception {
		return JsonPath.read(body(answer), "$.password");
	}

	private static String body(ResultActions answer) throws Exception {
		return answer.andReturn().getResponse().getContentAsString();
	}

	private Cookie register(String name, String phone) throws Exception {
		return customerCookie(send(post("/api/customer/account"), null,
				"{\"name\":\"%s\",\"phone\":\"%s\",\"password\":\"%s\"}".formatted(name, phone, PASSWORD))
				.andExpect(status().isCreated()));
	}

	private ResultActions signIn(String password) throws Exception {
		return signIn(PHONE, password, "127.0.0.1");
	}

	private ResultActions signIn(String phone, String password, String address) throws Exception {
		return send(post("/api/customer/session").with(request -> {
			request.setRemoteAddr(address);
			return request;
		}), null, "{\"phone\":\"%s\",\"password\":\"%s\"}".formatted(phone, password));
	}

	private ResultActions setPassword(Cookie session, String password) throws Exception {
		return send(put("/api/customer/password"), session, "{\"newPassword\":\"" + password + "\"}");
	}

	private ResultActions send(MockHttpServletRequestBuilder request, Cookie cookie, String json) throws Exception {
		if (cookie != null) {
			request.cookie(cookie);
		}
		return mvc.perform(request.with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json));
	}

	private static Cookie customerCookie(ResultActions answer) {
		return answer.andReturn().getResponse().getCookie("customer-access");
	}

	private void expectSession(Cookie session, boolean signedIn, boolean newPasswordRequired) throws Exception {
		mvc.perform(get("/api/customer/session").cookie(session)).andExpect(status().isOk())
				.andExpect(jsonPath("$.signedIn").value(signedIn))
				.andExpect(jsonPath("$.newPasswordRequired").value(newPasswordRequired));
	}
}
