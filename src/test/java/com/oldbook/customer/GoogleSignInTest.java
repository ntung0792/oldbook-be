package com.oldbook.customer;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.oldbook.IntegrationTest;
import com.oldbook.customer.GoogleProof.GoogleUser;
import com.oldbook.owner.OwnerService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Sign-in with Google, with tokens from a server on this computer instead of the real Google. */
@IntegrationTest
class GoogleSignInTest {

	private static final FakeGoogle GOOGLE = new FakeGoogle();
	private static final String PHONE = "0900000123";
	private static final String PASSWORD = "sách cũ hay";

	@DynamicPropertySource
	static void settings(DynamicPropertyRegistry registry) {
		registry.add("google.client-id", () -> FakeGoogle.CLIENT_ID);
		registry.add("google.keys-url", GOOGLE::keysUrl);
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	OwnerService owners;

	@Autowired
	GoogleAccounts accounts;

	/** A browser that opened a page with Google's button. */
	private record Browser(Cookie cookie, String nonce) {
	}

	Browser browser;

	@BeforeEach
	void prepare() throws Exception {
		clear();
		browser = openButton();
	}

	@AfterEach
	void clear() {
		for (String table : List.of("attempt", "customer")) {
			jdbc.sql("DELETE FROM " + table).update();
		}
	}

	// The button

	@Test
	void givesTheWebsiteTheClientIdAndAValueThatBelongsToTheBrowser() throws Exception {
		assertThat(browser.cookie().isHttpOnly()).isTrue();
		assertThat(browser.cookie().getSecure()).isTrue();
		assertThat(browser.cookie().getAttribute("SameSite")).isEqualTo("Strict");
		// The page could be read by a script. It never contains the secret half.
		assertThat(browser.nonce()).isNotEqualTo(browser.cookie().getValue());
		assertThat(openButton().nonce()).isNotEqualTo(browser.nonce());

		// A second tab gets the same value and changes nothing for the first one.
		ResultActions second = mvc.perform(get("/api/customer/google").cookie(browser.cookie()));
		second.andExpect(jsonPath("$.clientId").value(FakeGoogle.CLIENT_ID))
				.andExpect(jsonPath("$.nonce").value(browser.nonce()));
		assertThat(second.andReturn().getResponse().getCookie("google-nonce")).isNull();
	}

	// Signing in

	@Test
	void createsACustomerTheFirstTimeAndFindsItTheNextTime() throws Exception {
		MockHttpServletResponse first = signIn(token("111")).andExpect(status().isOk())
				.andExpect(content().json("{\"signedIn\":true,\"newPasswordRequired\":false}"))
				.andReturn().getResponse();
		account(first).andExpect(status().isOk())
				.andExpect(jsonPath("$.name").value("Trần Văn Mẫu"))
				.andExpect(jsonPath("$.phone").isEmpty())
				.andExpect(jsonPath("$.google.email").value("111@example.com"));

		// The email address and name at Google have changed. Only the number counts.
		browser = openButton();
		signIn(token("111", claims -> {
			claims.put("email", "new@example.com");
			claims.put("name", "Other");
		})).andExpect(status().isOk());
		assertThat(count("customer")).isEqualTo(1);
		account(first).andExpect(jsonPath("$.name").value("Trần Văn Mẫu"))
				.andExpect(jsonPath("$.google.email").value("new@example.com"));
	}

	/** Nobody checks the number. So it opens nothing, and does not keep its real holder from registering. */
	@Test
	void savesAPhoneNumberThatIsOnlyForContact() throws Exception {
		MockHttpServletResponse signedIn = signIn(token("111")).andReturn().getResponse();
		Cookie customer = signedIn.getCookie("customer-access");
		send(put("/api/customer/account"), "{\"name\":\"Mẫu\",\"contactPhone\":\"+84 900.000.123\"}", customer)
				.andExpect(status().isOk()).andExpect(jsonPath("$.contactPhone").value("0900000123"))
				.andExpect(jsonPath("$.phone").isEmpty());
		account(signedIn).andExpect(jsonPath("$.contactPhone").value("0900000123"));

		send(put("/api/customer/account"), "{\"name\":\"Mẫu\",\"contactPhone\":\"12345\"}", customer)
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields[0].field").value("contactPhone"))
				.andExpect(jsonPath("$.fields[0].code").value("INVALID"));
		send(post("/api/customer/session"), "{\"phone\":\"0900000123\",\"password\":\"sách cũ hay\"}")
				.andExpect(status().isUnauthorized());
		register();
		account(signedIn).andExpect(jsonPath("$.contactPhone").value("0900000123"));

		send(put("/api/customer/account"), "{\"name\":\"Mẫu\",\"contactPhone\":\" \"}", customer)
				.andExpect(status().isOk()).andExpect(jsonPath("$.contactPhone").isEmpty());
	}

	@Test
	void neverGivesOwnerAccess() throws Exception {
		owners.setOwner("111@example.com", "a long password");
		MockHttpServletResponse customer = signIn(token("111")).andExpect(status().isOk()).andReturn().getResponse();
		assertThat(customer.getCookie("owner-access")).isNull();
		assertThat(customer.getCookie("owner-refresh")).isNull();
		String access = customer.getCookie("customer-access").getValue();
		for (String name : List.of("customer-access", "owner-access")) {
			send(get("/api/admin/orders/new-count"), "", new Cookie(name, access)).andExpect(status().isUnauthorized());
		}
	}

	@Test
	void keepsAccountsWithTheSameEmailApart() throws Exception {
		signIn(token("111")).andExpect(status().isOk());
		browser = openButton();
		signIn(token("222", claims -> claims.put("email", "111@example.com"))).andExpect(status().isOk());
		assertThat(count("customer")).isEqualTo(2);
	}

	static Stream<Arguments> wrongClaims() {
		return Stream.of(
				wrong("another issuer", claims -> claims.put("iss", "https://accounts.example.com")),
				wrong("no issuer", claims -> claims.remove("iss")),
				wrong("a token for another website", claims -> claims.put("aud", "other.apps.googleusercontent.com")),
				wrong("a token for several websites",
						claims -> claims.put("aud", List.of(FakeGoogle.CLIENT_ID, "other"))),
				wrong("no audience", claims -> claims.remove("aud")),
				wrong("expired", claims -> claims.put("exp", Date.from(Instant.now().minusSeconds(120)))),
				wrong("no expiry", claims -> claims.remove("exp")),
				wrong("issued long ago", claims -> claims.put("iat", Date.from(Instant.now().minusSeconds(660)))),
				wrong("no time of issue", claims -> claims.remove("iat")),
				wrong("the value of another browser", claims -> claims.put("nonce", "something else")),
				wrong("no value for the browser", claims -> claims.remove("nonce")),
				wrong("no person", claims -> claims.remove("sub")));
	}

	private static Arguments wrong(String name, Consumer<Map<String, Object>> change) {
		return Arguments.of(name, change);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("wrongClaims")
	void refuses(String name, Consumer<Map<String, Object>> change) throws Exception {
		expectRefused(signIn(token("111", change)));
	}

	@Test
	void refusesTokensThatGoogleDidNotSign() throws Exception {
		var claims = FakeGoogle.claims("111", browser.nonce());
		String good = GOOGLE.sign(claims);
		String[] parts = good.split("\\.");
		// Signed with a public value instead of Google's private key.
		var symmetric = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID("first").build(),
				new JWTClaimsSet.Builder().subject("111").build());
		symmetric.sign(new MACSigner(FakeGoogle.CLIENT_ID.repeat(2).getBytes(StandardCharsets.UTF_8)));
		for (String token : List.of(
				FakeGoogle.sign(claims, FakeGoogle.newKey("first")),
				FakeGoogle.sign(claims, FakeGoogle.newKey("unknown")),
				parts[0] + "." + GOOGLE.sign(FakeGoogle.claims("222", browser.nonce())).split("\\.")[1] + "." + parts[2],
				"eyJhbGciOiJub25lIn0." + parts[1] + ".",
				symmetric.serialize(),
				"not a token")) {
			jdbc.sql("DELETE FROM attempt").update();
			expectRefused(signIn(token));
		}
	}

	@Test
	void refusesATokenInAnotherBrowserAndASecondTime() throws Exception {
		String token = token("111");
		Browser mine = browser;
		browser = openButton();
		expectRefused(signIn(token));
		expectRefused(send(post("/api/customer/google/session"), credential(token)));

		browser = mine;
		MockHttpServletResponse signedIn = signIn(token).andExpect(status().isOk()).andReturn().getResponse();
		assertThat(signedIn.getCookie("google-nonce").getMaxAge()).isZero();
	}

	@Test
	void createsOneAccountForTwoRequestsAtTheSameMoment() throws Exception {
		String token = token("111");
		Callable<Integer> signIn = () -> signIn(token).andReturn().getResponse().getStatus();
		try (var threads = Executors.newFixedThreadPool(4)) {
			for (var answer : threads.invokeAll(List.of(signIn, signIn, signIn, signIn))) {
				assertThat(answer.get()).isEqualTo(200);
			}
		}
		assertThat(count("customer")).isEqualTo(1);
	}

	@Test
	void acceptsAPersonWithoutNameOrCheckedEmail() throws Exception {
		signIn(token("111", claims -> {
			claims.remove("name");
			claims.put("email_verified", false);
		})).andExpect(status().isOk());
		assertThat(jdbc.sql("SELECT name FROM customer").query(String.class).single()).isEqualTo("Khách hàng");
		assertThat(jdbc.sql("SELECT count(email) FROM external_identity").query(Integer.class).single()).isZero();
		browser = openButton();
		signIn(token("222", claims -> claims.put("name", "a".repeat(300)))).andExpect(status().isOk());
	}

	@Test
	void limitsFailuresAndNewAccounts() throws Exception {
		for (int i = 0; i < 5; i++) {
			expectRefused(signIn("not a token"));
		}
		signIn(token("111")).andExpect(status().isTooManyRequests());

		jdbc.sql("DELETE FROM attempt").update();
		int created = 0;
		while (signIn(token("person" + created)).andReturn().getResponse().getStatus() == 200) {
			assertThat(++created).isLessThan(50);
		}
		assertThat(count("customer")).isEqualTo(created);
		// People who have an account are not affected.
		signIn(token("person0")).andExpect(status().isOk());
	}

	// Closed accounts

	@Test
	void doesNotOpenADisabledAccount() throws Exception {
		signIn(token("111"));
		jdbc.sql("UPDATE customer SET disabled_at = now()").update();
		signIn(token("111")).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
		assertThat(count("customer")).isEqualTo(1);
	}

	/** Someone who took over the account could have linked their own Google account. */
	@Test
	void isNoWayAroundATemporaryPassword() throws Exception {
		Cookie customer = register();
		link(customer, PASSWORD, token("111")).andExpect(status().isNoContent());
		for (var expected : Map.of("1 hour", "TEMPORARY_PASSWORD_REQUIRED", "-1 hour", "TEMPORARY_PASSWORD_EXPIRED")
				.entrySet()) {
			jdbc.sql("UPDATE customer SET temporary_until = now() + CAST(:time AS interval)")
					.param("time", expected.getKey()).update();
			signIn(token("111")).andExpect(status().isUnauthorized())
					.andExpect(jsonPath("$.code").value(expected.getValue()));
		}
	}

	// Linking

	@Test
	void linksOnlyWithTheCurrentPasswordAndGoogle() throws Exception {
		Cookie customer = register();
		link(customer, "wrong password", token("111")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].code").value("INCORRECT"));
		expectRefused(link(customer, PASSWORD, "not a token"));
		send(put("/api/customer/google"), "{\"credential\":\"" + token("111") + "\"}", customer, browser.cookie())
				.andExpect(status().isBadRequest());
		assertThat(count("external_identity")).isZero();

		link(customer, PASSWORD, token("111")).andExpect(status().isNoContent());
		// Doing the same again changes nothing.
		link(customer, PASSWORD, token("111")).andExpect(status().isNoContent());
		MockHttpServletResponse google = signIn(token("111")).andExpect(status().isOk()).andReturn().getResponse();
		account(google).andExpect(jsonPath("$.phone").value(PHONE));
		assertThat(count("customer")).isEqualTo(1);

		link(customer, PASSWORD, token("222")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("GOOGLE_ALREADY_LINKED"));
	}

	@Test
	void doesNotLinkByItselfOrTakeAnAccountFromSomeoneElse() throws Exception {
		Cookie customer = register();
		signIn(token("111")).andExpect(status().isOk());
		assertThat(count("customer")).isEqualTo(2);
		link(customer, PASSWORD, token("111")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("GOOGLE_ACCOUNT_TAKEN"));
	}

	@Test
	void refusesToLinkWhenThePasswordWasJustReplaced() throws Exception {
		register();
		long id = jdbc.sql("SELECT id FROM customer").query(Long.class).single();
		assertThatThrownBy(() -> accounts.link(id, "an earlier hash", new GoogleUser("111", null, null)))
				.hasMessage("SIGN_IN_REQUIRED");
	}

	@Test
	void unlinksWithThePasswordAndEndsLoginsFromGoogle() throws Exception {
		Cookie customer = register();
		link(customer, PASSWORD, token("111"));
		MockHttpServletResponse google = signIn(token("111")).andReturn().getResponse();

		unlink(customer, "wrong password").andExpect(status().isBadRequest());
		MockHttpServletResponse after = unlink(customer, PASSWORD).andExpect(status().isNoContent())
				.andReturn().getResponse();
		account(google).andExpect(status().isUnauthorized());
		account(after).andExpect(status().isOk()).andExpect(jsonPath("$.google").isEmpty());
		signIn(token("111")).andExpect(status().isOk());
		assertThat(count("customer")).isEqualTo(2);
	}

	/** Afterwards both ways open the same account, and the customer can also leave Google. */
	@Test
	void addsAPhoneNumberAndAPasswordToAGoogleAccount() throws Exception {
		MockHttpServletResponse google = signIn(token("111")).andReturn().getResponse();
		Cookie customer = google.getCookie("customer-access");
		send(put("/api/customer/account"), "{\"name\":\"Mẫu\",\"contactPhone\":\"0900000789\"}", customer);
		browser = openButton();
		createPassword(customer, PHONE, PASSWORD, token("111")).andExpect(status().isNoContent());

		account(google).andExpect(jsonPath("$.phone").value(PHONE)).andExpect(jsonPath("$.contactPhone").isEmpty())
				.andExpect(jsonPath("$.email").value("111@example.com"))
				.andExpect(jsonPath("$.google.email").value("111@example.com"));
		for (String name : List.of(PHONE, "111@example.com")) {
			send(post("/api/customer/session"), "{\"login\":\"%s\",\"password\":\"%s\"}".formatted(name, PASSWORD))
					.andExpect(status().isOk());
		}
		browser = openButton();
		signIn(token("111")).andExpect(status().isOk());
		assertThat(count("customer")).isEqualTo(1);

		browser = openButton();
		createPassword(customer, "0900000456", "another password", token("111")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("PASSWORD_EXISTS"));
		unlink(customer, PASSWORD).andExpect(status().isNoContent());
	}

	@Test
	void addsAPasswordOnlyWithTheSameGoogleAccountAndAFreePhoneNumber() throws Exception {
		register();
		Cookie customer = signIn(token("111")).andReturn().getResponse().getCookie("customer-access");
		browser = openButton();
		signIn(token("222")).andExpect(status().isOk());
		browser = openButton();
		expectRefused(createPassword(customer, "0900000456", PASSWORD, "not a token"));
		createPassword(customer, "0900000456", PASSWORD, token("222")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].code").value("OTHER_ACCOUNT"));
		createPassword(customer, "0900000456", "12345678", token("111")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("newPassword"));
		createPassword(customer, "123", PASSWORD, token("111")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("phone"));
		createPassword(customer, PHONE, PASSWORD, token("111")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].code").value("PHONE_TAKEN"));
		assertThat(jdbc.sql("SELECT count(*) FROM customer WHERE password_hash IS NOT NULL").query(Integer.class)
				.single()).isEqualTo(1);
		// Google's confirmation still counts, so only the number has to be entered again.
		createPassword(customer, "0900000456", PASSWORD, token("111")).andExpect(status().isNoContent());
	}

	@Test
	void keepsAnEmailAddressWithTheAccountThatHasItAlready() throws Exception {
		send(post("/api/customer/account"), """
				{"name":"Khác","phone":"0900000456","password":"sách cũ hay"}""")
				.andExpect(status().isCreated());
		jdbc.sql("UPDATE customer SET account_email = '111@example.com'").update();
		MockHttpServletResponse google = signIn(token("111")).andReturn().getResponse();
		assertThat(count("customer")).isEqualTo(2);
		browser = openButton();
		createPassword(google.getCookie("customer-access"), PHONE, PASSWORD, token("111"))
				.andExpect(status().isNoContent());
		account(google).andExpect(jsonPath("$.phone").value(PHONE)).andExpect(jsonPath("$.email").isEmpty());
	}

	@Test
	void addsGooglesEmailAddressWhenLinking() throws Exception {
		Cookie customer = register();
		link(customer, PASSWORD, token("111")).andExpect(status().isNoContent());
		send(get("/api/customer/account"), "", customer).andExpect(jsonPath("$.email").value("111@example.com"))
				.andExpect(jsonPath("$.emailVerified").value(true));
	}

	/** This helps accounts from before addresses were verified. */
	@Test
	void verifiesTheSameAddressWhenSigningInWithGoogle() throws Exception {
		Cookie customer = register();
		link(customer, PASSWORD, token("111"));
		jdbc.sql("UPDATE customer SET verified_email = NULL").update();
		browser = openButton();
		signIn(token("111", claims -> claims.put("email_verified", false))).andExpect(status().isOk());
		send(get("/api/customer/account"), "", customer).andExpect(jsonPath("$.emailVerified").value(false));

		browser = openButton();
		signIn(token("111")).andExpect(status().isOk());
		send(get("/api/customer/account"), "", customer).andExpect(jsonPath("$.emailVerified").value(true));
	}

	@Test
	void takesOnlyTheAddressThatTheCustomerChose() throws Exception {
		Cookie customer = register();
		link(customer, PASSWORD, token("111"));
		// Removed by the customer.
		jdbc.sql("UPDATE customer SET account_email = NULL, verified_email = NULL").update();
		browser = openButton();
		signIn(token("111"));
		send(get("/api/customer/account"), "", customer).andExpect(jsonPath("$.email").isEmpty());

		jdbc.sql("UPDATE customer SET account_email = 'own@example.com', verified_email = 'own@example.com'").update();
		browser = openButton();
		signIn(token("111"));
		send(get("/api/customer/account"), "", customer).andExpect(jsonPath("$.email").value("own@example.com"));

		// Entered by the customer, and still waiting.
		jdbc.sql("INSERT INTO email_verification (customer_id, address) SELECT id, '111@example.com' FROM customer")
				.update();
		browser = openButton();
		signIn(token("111"));
		send(get("/api/customer/account"), "", customer).andExpect(jsonPath("$.email").value("111@example.com"))
				.andExpect(jsonPath("$.emailVerified").value(true)).andExpect(jsonPath("$.pendingEmail").isEmpty());
	}

	@Test
	void cannotUnlinkTheOnlyWayToSignIn() throws Exception {
		MockHttpServletResponse google = signIn(token("111")).andReturn().getResponse();
		for (String password : List.of("", "anything", "nobody")) {
			unlink(google.getCookie("customer-access"), password).andExpect(status().isBadRequest());
		}
		long id = jdbc.sql("SELECT id FROM customer").query(Long.class).single();
		assertThatThrownBy(() -> accounts.unlink(id)).hasMessage("SIGN_IN_REQUIRED");
		assertThat(count("external_identity")).isEqualTo(1);
	}

	@Test
	void linksOnlyForSignedInCustomers() throws Exception {
		send(put("/api/customer/google"), "{}").andExpect(status().isUnauthorized());
		send(post("/api/customer/google/unlinking"), "{}").andExpect(status().isUnauthorized());
	}

	// Deleting

	@Test
	void deletesAnAccountWithoutPasswordOnlyAfterGoogleConfirmsTheSamePerson() throws Exception {
		Cookie customer = signIn(token("111")).andReturn().getResponse().getCookie("customer-access");
		delete(customer, "{}").andExpect(jsonPath("$.fields[0].field").value("credential"));
		delete(customer, "{\"currentPassword\":\"nobody\"}").andExpect(status().isBadRequest());
		delete(customer, credential(token("222"))).andExpect(jsonPath("$.fields[0].code").value("OTHER_ACCOUNT"));
		expectRefused(delete(customer, credential("not a token")));
		assertThat(count("customer")).isEqualTo(1);
		delete(customer, credential(token("111"))).andExpect(status().isNoContent());
		assertThat(count("customer") + count("external_identity")).isZero();
	}

	@Test
	void stillNeedsThePasswordWhenThereIsOne() throws Exception {
		Cookie customer = register();
		link(customer, PASSWORD, token("111"));
		delete(customer, credential(token("111"))).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("currentPassword"));
		delete(customer, "{\"currentPassword\":\"" + PASSWORD + "\"}").andExpect(status().isNoContent());
	}

	// The owner

	@Test
	void letsTheOwnerFindAGoogleAccountByEmailButNotGiveItAPassword() throws Exception {
		signIn(token("111"));
		owners.setOwner("chutiem", "a long password");
		Cookie owner = send(post("/api/admin/session"), "{\"username\":\"chutiem\",\"password\":\"a long password\"}")
				.andReturn().getResponse().getCookie("owner-access");
		String found = send(post("/api/admin/customers/search"), "{\"email\":\" 111@Example.com \"}", owner)
				.andExpect(status().isOk()).andExpect(jsonPath("$.phone").isEmpty())
				.andExpect(jsonPath("$.googleEmail").value("111@example.com"))
				.andReturn().getResponse().getContentAsString();
		send(post("/api/admin/customers/search"), "{\"email\":\"111\"}", owner).andExpect(status().isNotFound());
		send(post("/api/admin/customers/search"), "{}", owner).andExpect(status().isBadRequest());

		Object id = JsonPath.read(found, "$.id");
		send(post("/api/admin/customers/" + id + "/temporary-password"), "", owner).andExpect(status().isNotFound());
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void keepsEverythingPersonalOutOfTheLogs(CapturedOutput output) throws Exception {
		String token = token("111");
		signIn(token).andExpect(status().isOk());
		signIn(token + "x");
		assertThat(output).contains("POST /api/customer/google/session 200")
				.doesNotContain(token, "111@example.com", "Trần Văn Mẫu", browser.nonce(), browser.cookie().getValue());
	}

	private void expectRefused(ResultActions answer) throws Exception {
		answer.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("GOOGLE_SIGN_IN_FAILED"));
	}

	private int count(String table) {
		return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
	}

	private Browser openButton() throws Exception {
		MockHttpServletResponse answer = mvc.perform(get("/api/customer/google")).andExpect(status().isOk())
				.andReturn().getResponse();
		return new Browser(answer.getCookie("google-nonce"), JsonPath.read(answer.getContentAsString(), "$.nonce"));
	}

	private String token(String subject) {
		return token(subject, claims -> {
		});
	}

	private String token(String subject, Consumer<Map<String, Object>> change) {
		Map<String, Object> claims = new HashMap<>(FakeGoogle.claims(subject, browser.nonce()));
		change.accept(claims);
		return GOOGLE.sign(claims);
	}

	private static String credential(String token) {
		return "{\"credential\":\"" + token + "\"}";
	}

	private ResultActions signIn(String token) throws Exception {
		return send(post("/api/customer/google/session"), credential(token), browser.cookie());
	}

	private Cookie register() throws Exception {
		return send(post("/api/customer/account"),
				"{\"name\":\"Mẫu\",\"phone\":\"%s\",\"password\":\"%s\"}".formatted(PHONE, PASSWORD))
				.andExpect(status().isCreated()).andReturn().getResponse().getCookie("customer-access");
	}

	private ResultActions createPassword(Cookie customer, String phone, String password, String token)
			throws Exception {
		return send(post("/api/customer/password"), "{\"phone\":\"%s\",\"newPassword\":\"%s\",\"credential\":\"%s\"}"
				.formatted(phone, password, token), customer, browser.cookie());
	}

	private ResultActions link(Cookie customer, String password, String token) throws Exception {
		return send(put("/api/customer/google"),
				"{\"credential\":\"%s\",\"currentPassword\":\"%s\"}".formatted(token, password), customer,
				browser.cookie());
	}

	private ResultActions unlink(Cookie customer, String password) throws Exception {
		return send(post("/api/customer/google/unlinking"), "{\"currentPassword\":\"" + password + "\"}", customer);
	}

	private ResultActions delete(Cookie customer, String json) throws Exception {
		return send(post("/api/customer/account/deletion"), json, customer, browser.cookie());
	}

	private ResultActions account(MockHttpServletResponse signedIn) throws Exception {
		return send(get("/api/customer/account"), "", signedIn.getCookie("customer-access"));
	}

	private ResultActions send(MockHttpServletRequestBuilder request, String json, Cookie... cookies) throws Exception {
		if (cookies.length > 0) {
			request.cookie(cookies);
		}
		return mvc.perform(request.with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json));
	}
}
