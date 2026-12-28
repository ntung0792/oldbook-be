package com.oldbook.customer;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.oldbook.IntegrationTest;
import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.VisitorId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;

/** A store without a Google client ID, and a store that cannot reach Google. */
@IntegrationTest
class GoogleOffTest {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	AttemptLimiter limiter;

	@Autowired
	VisitorId visitorId;

	@Test
	void showsNoButtonAndRefusesTokens() throws Exception {
		var answer = mvc.perform(get("/api/customer/google")).andExpect(status().isOk())
				.andExpect(jsonPath("$.clientId").isEmpty()).andExpect(jsonPath("$.nonce").isEmpty());
		assertThat(answer.andReturn().getResponse().getCookie("google-nonce")).isNull();
		mvc.perform(post("/api/customer/google/session").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"credential\":\"anything\"}")).andExpect(status().isNotFound());
	}

	@Test
	void blamesNobodyWhenGoogleCannotBeReached() {
		jdbc.sql("DELETE FROM attempt").update();
		// Nothing listens on this port.
		var proof = new GoogleProof(new GoogleProperties(FakeGoogle.CLIENT_ID, "http://localhost:1/certs"), limiter,
				visitorId, true);
		String token = new FakeGoogle().sign(FakeGoogle.claims("111", "nonce"));
		var request = new MockHttpServletRequest();
		assertThatThrownBy(() -> proof.check(token, request)).hasMessage("GOOGLE_UNAVAILABLE");
		assertThat(jdbc.sql("SELECT count(*) FROM attempt").query(Integer.class).single()).isZero();
	}
}
