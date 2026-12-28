package com.oldbook.signin;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

import javax.crypto.spec.SecretKeySpec;

import com.oldbook.IntegrationTest;
import com.oldbook.owner.OwnerService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

/** The life of access and refresh tokens, and every way to misuse them. */
@IntegrationTest
class TokensTest {

	private static final String PHONE = "0900000123";
	private static final String PASSWORD = "a good password";

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	OwnerService owners;

	@Autowired
	Logins logins;

	@Autowired
	EndedLogins endedLogins;

	@Autowired
	AccessTokens accessTokens;

	@Autowired
	TransactionTemplate transaction;

	@BeforeEach
	void prepare() {
		for (String table : List.of("attempt", "customer", "login")) {
			jdbc.sql("DELETE FROM " + table).update();
		}
		owners.setOwner("chutiem", "a long password");
	}

	/** The cookies of one browser. */
	private record Browser(Cookie access, Cookie refresh) {

		static Browser of(ResultActions answer) {
			MockHttpServletResponse response = answer.andReturn().getResponse();
			String side = response.getCookie("owner-access") == null ? "customer" : "owner";
			return new Browser(response.getCookie(side + "-access"), response.getCookie(side + "-refresh"));
		}
	}

	// Cookies

	@Test
	void keepsBothTokensInProtectedCookiesAndOutOfTheAnswer() throws Exception {
		ResultActions answer = register();
		Browser customer = Browser.of(answer);
		Browser owner = signInAsOwner();
		for (Cookie cookie : List.of(customer.access(), customer.refresh(), owner.access(), owner.refresh())) {
			assertThat(cookie.isHttpOnly()).as(cookie.getName()).isTrue();
			assertThat(cookie.getSecure()).as(cookie.getName()).isTrue();
			assertThat(cookie.getAttribute("SameSite")).as(cookie.getName()).isEqualTo("Strict");
		}
		assertThat(customer.access().getPath()).isEqualTo("/api");
		assertThat(customer.refresh().getPath()).isEqualTo("/api/customer/session");
		assertThat(owner.access().getPath()).isEqualTo("/api/admin");
		assertThat(owner.refresh().getPath()).isEqualTo("/api/admin/session");
		assertThat(customer.access().getMaxAge()).isBetween(590, 600);
		assertThat(customer.refresh().getMaxAge()).isBetween(days(30) - 10, days(30));
		assertThat(owner.refresh().getMaxAge()).isBetween(days(7) - 10, days(7));
		assertThat(answer.andReturn().getResponse().getContentAsString())
				.doesNotContain(customer.access().getValue(), customer.refresh().getValue());
	}

	/** Otherwise a page that sends two requests at the same moment could have the second one refused. */
	@Test
	void keepsTheProtectionAgainstOtherSitesUnchangedWhileSignedIn() throws Exception {
		MockHttpServletResponse response = mvc.perform(get("/api/admin/orders/new-count")
				.cookie(signInAsOwner().access(), new Cookie("XSRF-TOKEN", "the-current-value")))
				.andExpect(status().isOk()).andReturn().getResponse();
		assertThat(response.getHeaders("Set-Cookie")).isEmpty();
	}

	private static int days(int days) {
		return (int) Duration.ofDays(days).toSeconds();
	}

	@Test
	void createsNoSession() throws Exception {
		var response = register().andReturn();
		assertThat(response.getRequest().getSession(false)).isNull();
		assertThat(response.getResponse().getHeaders("Set-Cookie")).noneMatch(cookie -> cookie.contains("SESSION"));
	}

	@Test
	void storesOnlyAHashOfTheRefreshToken() throws Exception {
		Browser browser = Browser.of(register());
		assertThat(browser.refresh().getValue()).hasSize(43);
		assertThat(jdbc.sql("SELECT login::text || refresh_token::text FROM login JOIN refresh_token ON login_id = login.id")
				.query(String.class).list()).hasSize(1)
				.noneMatch(row -> row.contains(browser.refresh().getValue()));
	}

	// Access tokens

	@Test
	void containsNothingPersonal() throws Exception {
		String[] parts = Browser.of(register()).access().getValue().split("\\.");
		String claims = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
		assertThat(claims).contains("\"role\":\"CUSTOMER\"", "\"iss\":\"oldbook\"", "\"jti\"")
				.doesNotContain(PHONE, "Mẫu");
	}

	@Test
	void refusesEveryForgedOrOldToken() throws Exception {
		signInAsOwner();
		long login = jdbc.sql("SELECT id FROM login").query(Long.class).single();
		Instant later = Instant.now().plusSeconds(60);
		assertThat(ownerStatus(token(KEY, "oldbook", "owner", "OWNER", login, later))).isEqualTo(200);

		Map<String, String> bad = new LinkedHashMap<>();
		bad.put("other key", token("another-key-another-key-another-key", "oldbook", "owner", "OWNER", login, later));
		bad.put("other issuer", token(KEY, "someone", "owner", "OWNER", login, later));
		bad.put("expired", token(KEY, "oldbook", "owner", "OWNER", login, Instant.now().minusSeconds(1)));
		bad.put("no expiry", token(KEY, "oldbook", "owner", "OWNER", login, null));
		bad.put("customer as owner", token(KEY, "oldbook", "customer:1", "OWNER", login, later));
		bad.put("owner as customer", token(KEY, "oldbook", "owner", "CUSTOMER", login, later));
		bad.put("unknown role", token(KEY, "oldbook", "owner", "ADMIN", login, later));
		bad.put("no person", token(KEY, "oldbook", "", "OWNER", login, later));
		bad.put("no login", token(KEY, "oldbook", "owner", "OWNER", null, later));
		bad.put("other algorithm", token(KEY.repeat(2), MacAlgorithm.HS512, "oldbook", "owner", "OWNER", login, later));
		bad.put("no token", "nonsense");
		for (var entry : bad.entrySet()) {
			assertThat(ownerStatus(entry.getValue())).as(entry.getKey()).isEqualTo(401);
		}
	}

	@Test
	void refusesAChangedOrUnsignedToken() throws Exception {
		String[] parts = signInAsOwner().access().getValue().split("\\.");
		String claims = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
		String none = encode("{\"alg\":\"none\"}");
		assertThat(ownerStatus(String.join(".", parts))).isEqualTo(200);
		assertThat(ownerStatus(parts[0] + "." + encode(claims.replace("oldbook", "oldbooK")) + "." + parts[2]))
				.isEqualTo(401);
		assertThat(ownerStatus(none + "." + parts[1] + ".")).isEqualTo(401);
		assertThat(ownerStatus(none + "." + parts[1] + "." + parts[2])).isEqualTo(401);
	}

	@Test
	void givesACustomerNoOwnerAccessWithAChangedRole() throws Exception {
		String[] parts = Browser.of(register()).access().getValue().split("\\.");
		String claims = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
				.replace("CUSTOMER", "OWNER").replaceAll("customer:\\d+", "owner");
		assertThat(claims).contains("\"role\":\"OWNER\"", "\"sub\":\"owner\"");
		assertThat(ownerStatus(parts[0] + "." + encode(claims) + "." + parts[2])).isEqualTo(401);
	}

	/** An old cookie must never keep anyone from looking at books or ordering as a guest. */
	@Test
	void treatsABadTokenAsAGuest() throws Exception {
		mvc.perform(get("/api/books").cookie(new Cookie("customer-access", "nonsense"))).andExpect(status().isOk());
		mvc.perform(get("/api/customer/session").cookie(new Cookie("customer-access", "nonsense")))
				.andExpect(status().isOk()).andExpect(jsonPath("$.signedIn").value(false));
	}

	@Test
	void checksAnAccessTokenWithoutTheDatabase() throws Exception {
		Cookie access = Browser.of(register()).access();
		transaction.executeWithoutResult(status -> {
			// Any query on these tables would now wait until this transaction ends.
			jdbc.sql("LOCK TABLE login, refresh_token, customer IN ACCESS EXCLUSIVE MODE").update();
			try (var thread = Executors.newSingleThreadExecutor()) {
				assertThat(thread.submit(() -> session(access))).succeedsWithin(Duration.ofSeconds(5))
						.isEqualTo("200 {\"signedIn\":true,\"newPasswordRequired\":false}");
			}
		});
	}

	private String session(Cookie access) throws Exception {
		var response = mvc.perform(get("/api/customer/session").cookie(access)).andReturn().getResponse();
		return response.getStatus() + " " + response.getContentAsString();
	}

	// Refresh tokens

	@Test
	void replacesBothTokens() throws Exception {
		Browser first = Browser.of(register());
		Browser second = Browser.of(refresh("customer", first.refresh()).andExpect(status().isNoContent()));
		assertThat(second.access().getValue()).isNotEqualTo(first.access().getValue());
		assertThat(second.refresh().getValue()).isNotEqualTo(first.refresh().getValue());
		assertThat(session(second.access())).startsWith("200 {\"signedIn\":true");
		refresh("customer", second.refresh()).andExpect(status().isNoContent());
		assertThat(jdbc.sql("SELECT count(*) FROM login").query(Integer.class).single()).isEqualTo(1);
	}

	@Test
	void doesNotMakeALoginLonger() throws Exception {
		Browser first = Browser.of(register());
		jdbc.sql("UPDATE login SET expires_at = now() + interval '5 minutes'").update();
		Browser second = Browser.of(refresh("customer", first.refresh()));
		assertThat(second.refresh().getMaxAge()).isLessThanOrEqualTo(300);
		assertThat(second.access().getMaxAge()).isLessThanOrEqualTo(300);
	}

	@Test
	void refusesTheRefreshTokenAfterTheLoginExpired() throws Exception {
		Browser browser = signInAsOwner();
		jdbc.sql("UPDATE login SET expires_at = now()").update();
		expectRefreshRefused("owner", browser);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void endsTheWholeLoginWhenAnOldTokenIsUsedAgain(CapturedOutput output) throws Exception {
		Browser stolen = Browser.of(register());
		Browser elsewhere = Browser.of(signIn());
		Browser current = Browser.of(refresh("customer", stolen.refresh()));
		jdbc.sql("UPDATE refresh_token SET used_at = used_at - interval '31 seconds'").update();

		expectRefreshRefused("customer", stolen);
		// Also for the newest tokens of this login, because nobody knows who has them.
		assertThat(session(current.access())).contains("\"signedIn\":false");
		expectRefreshRefused("customer", current);
		refresh("customer", elsewhere.refresh()).andExpect(status().isNoContent());
		assertThat(output).contains("used twice").doesNotContain(stolen.refresh().getValue(),
				current.refresh().getValue(), current.access().getValue(), PHONE);
	}

	/** For example two tabs that open again in the morning. */
	@Test
	void keepsEverybodySignedInWhenOneTokenArrivesSeveralTimesAtOnce() throws Exception {
		Browser first = Browser.of(register());
		List<Callable<MockHttpServletResponse>> requests = Stream.generate(
				() -> (Callable<MockHttpServletResponse>) () -> refresh("customer", first.refresh()).andReturn().getResponse())
				.limit(6).toList();
		List<MockHttpServletResponse> answers;
		try (var threads = Executors.newFixedThreadPool(6)) {
			answers = threads.invokeAll(requests).stream().map(future -> future.resultNow()).toList();
		}
		assertThat(answers).allMatch(answer -> answer.getStatus() == 204 && answer.getCookie("customer-access") != null);
		// Only one of them gets the next refresh token, so there is never a second line of tokens.
		List<Cookie> next = answers.stream().map(answer -> answer.getCookie("customer-refresh"))
				.filter(cookie -> cookie != null).toList();
		assertThat(next).hasSize(1);
		refresh("customer", next.getFirst()).andExpect(status().isNoContent());
	}

	@Test
	void refusesUnknownMissingAndForeignRefreshTokens() throws Exception {
		mvc.perform(post("/api/customer/session/refresh").with(csrf())).andExpect(status().isUnauthorized());
		refresh("customer", new Cookie("customer-refresh", "unknown")).andExpect(status().isUnauthorized());
		Browser owner = signInAsOwner();
		Browser customer = Browser.of(register());
		refresh("customer", new Cookie("customer-refresh", owner.refresh().getValue()))
				.andExpect(status().isUnauthorized());
		refresh("owner", new Cookie("owner-refresh", customer.refresh().getValue()))
				.andExpect(status().isUnauthorized());
		// Trying it does no harm to the real login.
		refresh("owner", owner.refresh()).andExpect(status().isNoContent());
	}

	@Test
	void asksForARefreshInsteadOfTreatingTheCustomerAsAGuest() throws Exception {
		Browser browser = Browser.of(register());
		mvc.perform(get("/api/customer/session").cookie(browser.refresh())).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("SIGN_IN_REQUIRED"));
	}

	@Test
	void refusesRefreshAndSignOutFromOtherSites() throws Exception {
		Browser browser = Browser.of(register());
		mvc.perform(post("/api/customer/session/refresh").cookie(browser.refresh())).andExpect(status().isForbidden());
		mvc.perform(delete("/api/customer/session").cookie(browser.access(), browser.refresh()))
				.andExpect(status().isForbidden());
		mvc.perform(delete("/api/customer/sessions").cookie(browser.access())).andExpect(status().isForbidden());
		refresh("customer", browser.refresh()).andExpect(status().isNoContent());
	}

	// Ending

	@ParameterizedTest
	@ValueSource(strings = { "both", "access", "refresh" })
	void signsOutWithWhateverTheBrowserStillHas(String kept) throws Exception {
		Browser here = Browser.of(register());
		Browser elsewhere = Browser.of(signIn());
		var request = delete("/api/customer/session").with(csrf());
		if (!kept.equals("refresh")) {
			request.cookie(here.access());
		}
		if (!kept.equals("access")) {
			request.cookie(here.refresh());
		}
		Browser cleared = Browser.of(mvc.perform(request).andExpect(status().isNoContent()));
		assertThat(cleared.access().getMaxAge()).isZero();
		assertThat(cleared.refresh().getMaxAge()).isZero();

		assertThat(session(here.access())).contains("\"signedIn\":false");
		expectRefreshRefused("customer", here);
		assertThat(session(elsewhere.access())).contains("\"signedIn\":true");
	}

	@Test
	void signsOutEverywhere() throws Exception {
		Browser here = Browser.of(register());
		Browser elsewhere = Browser.of(signIn());
		Browser owner = signInAsOwner();
		mvc.perform(delete("/api/customer/sessions").cookie(here.access()).with(csrf()))
				.andExpect(status().isNoContent());
		for (Browser browser : List.of(here, elsewhere)) {
			assertThat(session(browser.access())).contains("\"signedIn\":false");
			expectRefreshRefused("customer", browser);
		}
		assertThat(ownerStatus(owner.access().getValue())).isEqualTo(200);

		Browser ownerElsewhere = signInAsOwner();
		mvc.perform(delete("/api/admin/sessions").cookie(owner.access()).with(csrf())).andExpect(status().isNoContent());
		assertThat(ownerStatus(ownerElsewhere.access().getValue())).isEqualTo(401);
		expectRefreshRefused("owner", ownerElsewhere);
		Browser customer = Browser.of(signIn());
		assertThat(session(customer.access())).contains("\"signedIn\":true");
	}

	@Test
	void needsASignInToSignOutEverywhere() throws Exception {
		mvc.perform(delete("/api/customer/sessions").with(csrf())).andExpect(status().isUnauthorized());
	}

	@Test
	void endsOldTokensWhenThePasswordOrTheAccountChanges() throws Exception {
		Browser before = Browser.of(register());
		Browser after = Browser.of(change("/api/customer/password", before,
				"{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"another password\"}"));
		expectRefreshRefused("customer", before);
		assertThat(session(before.access())).contains("\"signedIn\":false");

		mvc.perform(post("/api/customer/account/deletion").cookie(after.access()).with(csrf())
				.contentType(MediaType.APPLICATION_JSON).content("{\"currentPassword\":\"another password\"}"))
				.andExpect(status().isNoContent());
		expectRefreshRefused("customer", after);
		assertThat(session(after.access())).contains("\"signedIn\":false");
	}

	@Test
	void endsOldTokensWhenTheOwnerPasswordChanges() throws Exception {
		Browser owner = signInAsOwner();
		owners.setOwner("chutiem", "a long password");
		assertThat(ownerStatus(owner.access().getValue())).isEqualTo(401);
		expectRefreshRefused("owner", owner);
	}

	/** A command such as set-owner runs beside the server, and a restart forgets everything in memory. */
	@Test
	void learnsAboutLoginsThatEndedOutsideThisServer() throws Exception {
		Browser owner = signInAsOwner();
		jdbc.sql("UPDATE login SET ended_at = now()").update();
		assertThat(ownerStatus(owner.access().getValue())).isEqualTo(200);
		endedLogins.refresh();
		assertThat(ownerStatus(owner.access().getValue())).isEqualTo(401);
	}

	@Test
	void endsNothingWhenTheTransactionFails() throws Exception {
		Browser owner = signInAsOwner();
		transaction.executeWithoutResult(status -> {
			logins.endAll(Person.OWNER);
			status.setRollbackOnly();
		});
		assertThat(ownerStatus(owner.access().getValue())).isEqualTo(200);
		refresh("owner", owner.refresh()).andExpect(status().isNoContent());
	}

	@Test
	void deletesOldLoginsOnly() throws Exception {
		register();
		signIn();
		signInAsOwner();
		jdbc.sql("UPDATE login SET expires_at = now() - interval '25 hours' WHERE customer_id IS NULL").update();
		jdbc.sql("UPDATE login SET ended_at = now() - interval '25 hours' WHERE id = (SELECT min(id) FROM login)")
				.update();
		logins.deleteOldLogins();
		assertThat(jdbc.sql("""
				SELECT count(*) FROM login JOIN refresh_token ON login_id = login.id WHERE customer_id IS NOT NULL
				""")
				.query(Integer.class).single()).isEqualTo(1);
		assertThat(jdbc.sql("SELECT count(*) FROM login").query(Integer.class).single()).isEqualTo(1);
	}

	// Helpers

	private static final String KEY = IntegrationTest.TOKEN_KEY;

	private static String token(String key, String issuer, String subject, String role, Long login, Instant expiry) {
		return token(key, MacAlgorithm.HS256, issuer, subject, role, login, expiry);
	}

	private static String token(String key, MacAlgorithm algorithm, String issuer, String subject, String role, Long login,
			Instant expiry) {
		JwtClaimsSet.Builder claims = JwtClaimsSet.builder().issuer(issuer).subject(subject).claim("role", role)
				.issuedAt(Instant.now().minusSeconds(600));
		if (login != null) {
			claims.claim("login", login);
		}
		if (expiry != null) {
			claims.expiresAt(expiry);
		}
		var secret = new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8),
				algorithm == MacAlgorithm.HS256 ? "HmacSHA256" : "HmacSHA512");
		return NimbusJwtEncoder.withSecretKey(secret).algorithm(algorithm).build()
				.encode(JwtEncoderParameters.from(claims.build())).getTokenValue();
	}

	private static String encode(String json) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
	}

	private int ownerStatus(String accessToken) throws Exception {
		return mvc.perform(get("/api/admin/session").cookie(new Cookie("owner-access", accessToken)))
				.andReturn().getResponse().getStatus();
	}

	private ResultActions register() throws Exception {
		return mvc.perform(post("/api/customer/account").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Mẫu\",\"phone\":\"" + PHONE + "\",\"password\":\"" + PASSWORD + "\"}"))
				.andExpect(status().isCreated());
	}

	private ResultActions signIn() throws Exception {
		return mvc.perform(post("/api/customer/session").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"phone\":\"" + PHONE + "\",\"password\":\"" + PASSWORD + "\"}")).andExpect(status().isOk());
	}

	private Browser signInAsOwner() throws Exception {
		return Browser.of(mvc.perform(post("/api/admin/session").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"username\":\"chutiem\",\"password\":\"a long password\"}")).andExpect(status().isOk()));
	}

	private ResultActions change(String address, Browser browser, String json) throws Exception {
		return mvc.perform(put(address)
				.cookie(browser.access()).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json))
				.andExpect(status().isNoContent());
	}

	private ResultActions refresh(String side, Cookie token) throws Exception {
		String area = side.equals("owner") ? "admin" : side;
		return mvc.perform(post("/api/" + area + "/session/refresh").cookie(token).with(csrf()));
	}

	/** The browser also forgets the useless cookies. */
	private void expectRefreshRefused(String side, Browser browser) throws Exception {
		Browser cleared = Browser.of(refresh(side, browser.refresh()).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("SIGN_IN_REQUIRED")));
		assertThat(cleared.access().getMaxAge()).isZero();
		assertThat(cleared.refresh().getMaxAge()).isZero();
	}
}
