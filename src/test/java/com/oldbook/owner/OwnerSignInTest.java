package com.oldbook.owner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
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
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.oldbook.IntegrationTest;
import com.oldbook.common.VisitorId;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

@IntegrationTest
class OwnerSignInTest {

	static final String PASSWORD = "a long password";

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	OwnerService owners;

	@Autowired
	VisitorId visitorId;

	@BeforeEach
	void prepare() {
		jdbc.sql("DELETE FROM attempt").update();
		owners.setOwner("chutiem", PASSWORD);
	}

	@ParameterizedTest
	@ValueSource(strings = { "GET /api/admin/session", "DELETE /api/admin/session", "PUT /api/admin/password",
			"GET /api/admin/anything-else", "POST /api/admin/anything-else" })
	void refusesVisitorsWhoAreNotSignedIn(String address) throws Exception {
		String[] parts = address.split(" ");
		mvc.perform(MockMvcRequestBuilders.request(HttpMethod.valueOf(parts[0]), parts[1]).with(csrf()))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("SIGN_IN_REQUIRED"));
	}

	@Test
	void signsInAndOut() throws Exception {
		Cookie session = signedInSession();
		assertThat(session.isHttpOnly()).isTrue();
		assertThat(session.getSecure()).isTrue();
		assertThat(session.getAttribute("SameSite")).isEqualToIgnoringCase("strict");

		mvc.perform(get("/api/admin/session").cookie(session))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.username").value("chutiem"));
		mvc.perform(delete("/api/admin/session").cookie(session).with(csrf())).andExpect(status().isNoContent());
		expectSignedOut(session);
	}

	@Test
	void givesTheSameAnswerForAWrongUsernameAndAWrongPassword() throws Exception {
		for (ResultActions answer : List.of(signIn("someone", PASSWORD), signIn("chutiem", "wrong password"))) {
			answer.andExpect(status().isUnauthorized())
					.andExpect(content().json("{\"code\":\"SIGN_IN_FAILED\",\"fields\":[]}"));
		}
	}

	@Test
	void refusesEverySignInBeforeAnOwnerExists() throws Exception {
		jdbc.sql("DELETE FROM owner").update();
		signIn("", "nobody").andExpect(status().isBadRequest());
		signIn("nobody", "nobody").andExpect(status().isUnauthorized());
	}

	@Test
	void blocksAVisitorAfterFiveFailures() throws Exception {
		for (int i = 0; i < 5; i++) {
			signIn("chutiem", "wrong").andExpect(status().isUnauthorized());
		}
		signIn("chutiem", PASSWORD)
				.andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("TOO_MANY_ATTEMPTS"));

		moveFailuresBack(Duration.ofMinutes(14));
		signIn("chutiem", PASSWORD).andExpect(status().isTooManyRequests());
		moveFailuresBack(Duration.ofMinutes(1));
		signIn("chutiem", PASSWORD).andExpect(status().isOk());
	}

	@Test
	void doesNotBlockFailuresThatAreFarApart() throws Exception {
		for (int i = 0; i < 6; i++) {
			signIn("chutiem", "wrong").andExpect(status().isUnauthorized());
			moveFailuresBack(Duration.ofMinutes(4));
		}
	}

	@Test
	void doesNotCountSuccessfulSignIns() throws Exception {
		for (int i = 0; i < 6; i++) {
			signIn("chutiem", PASSWORD).andExpect(status().isOk());
		}
	}

	@Test
	void keepsTheLimitWhenManyRequestsArriveTogether() throws Exception {
		List<Callable<Integer>> requests = IntStream.range(0, 12)
				.<Callable<Integer>>mapToObj(i -> () -> signIn("chutiem", "wrong").andReturn().getResponse().getStatus())
				.toList();
		try (var threads = Executors.newFixedThreadPool(12)) {
			var statuses = threads.invokeAll(requests).stream().map(future -> future.resultNow())
					.collect(Collectors.groupingBy(status -> status, Collectors.counting()));
			assertThat(statuses).containsEntry(401, 5L).containsEntry(429, 7L);
		}
	}

	@Test
	void endsASessionAfterTwelveIdleHours() throws Exception {
		Cookie session = signedInSession();
		makeIdle(Duration.ofHours(12).minusMinutes(1));
		mvc.perform(get("/api/admin/session").cookie(session)).andExpect(status().isOk());
		makeIdle(Duration.ofHours(12).plusMinutes(1));
		expectSignedOut(session);
	}

	@Test
	void changesThePasswordAndSignsOutOtherSessions() throws Exception {
		Cookie here = signedInSession();
		Cookie elsewhere = signedInSession();
		changePassword(here, PASSWORD, "another long password").andExpect(status().isNoContent());

		mvc.perform(get("/api/admin/session").cookie(here)).andExpect(status().isOk());
		expectSignedOut(elsewhere);
		signIn("chutiem", PASSWORD).andExpect(status().isUnauthorized());
		signIn("chutiem", "another long password").andExpect(status().isOk());
	}

	@Test
	void refusesAWrongCurrentPasswordOrAnUnsuitableNewOne() throws Exception {
		Cookie session = signedInSession();
		changePassword(session, "wrong", "another long password")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields[0].field").value("currentPassword"))
				.andExpect(jsonPath("$.fields[0].code").value("INCORRECT"));
		for (String unsuitable : List.of("too short", "ệ".repeat(30))) {
			changePassword(session, PASSWORD, unsuitable)
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.fields[0].field").value("newPassword"))
					.andExpect(jsonPath("$.fields[0].code").value("LENGTH"));
		}
	}

	@Test
	void refusesChangesFromOtherSites() throws Exception {
		Cookie session = signedInSession();
		mvc.perform(delete("/api/admin/session").cookie(session))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		mvc.perform(get("/api/admin/session").cookie(session)).andExpect(status().isOk());
	}

	@Test
	void storesNoReadablePasswordOrNetworkAddress() throws Exception {
		signIn("chutiem", "wrong");
		assertThat(jdbc.sql("SELECT password_hash FROM owner").query(String.class).single())
				.startsWith("$2").doesNotContain(PASSWORD);
		assertThat(jdbc.sql("SELECT visitor_id FROM attempt").query(String.class).single())
				.isEqualTo(visitorId.of("127.0.0.1")).doesNotContain("127");
	}

	private ResultActions signIn(String username, String password) throws Exception {
		return mvc.perform(post("/api/admin/session").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, password)));
	}

	private Cookie signedInSession() throws Exception {
		return signIn("chutiem", PASSWORD).andExpect(status().isOk()).andReturn().getResponse().getCookie("session");
	}

	private ResultActions changePassword(Cookie session, String current, String replacement) throws Exception {
		return mvc.perform(put("/api/admin/password").cookie(session).with(csrf())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"currentPassword\":\"%s\",\"newPassword\":\"%s\"}".formatted(current, replacement)));
	}

	private void expectSignedOut(Cookie session) throws Exception {
		mvc.perform(get("/api/admin/session").cookie(session)).andExpect(status().isUnauthorized());
	}

	private void moveFailuresBack(Duration time) {
		jdbc.sql("UPDATE attempt SET created_at = created_at - make_interval(secs => :secs)")
				.param("secs", time.toSeconds()).update();
	}

	private void makeIdle(Duration time) {
		long lastUsed = System.currentTimeMillis() - time.toMillis();
		jdbc.sql("UPDATE spring_session SET last_access_time = :time, expiry_time = :time + max_inactive_interval * 1000")
				.param("time", lastUsed).update();
	}
}
