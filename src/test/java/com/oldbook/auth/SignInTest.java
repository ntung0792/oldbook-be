package com.oldbook.auth;

import com.oldbook.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

@IntegrationTest
class SignInTest {

	@Autowired
	MockMvcTester mvc;

	@Test
	void signsInAndOut() {
		MvcTestResult login = login("admin", "mat-khau-thu", "10.0.0.1");
		assertThat(login).hasStatus(204);
		var session = (MockHttpSession) login.getRequest().getSession(false);
		assertThat(mvc.get().uri("/api/auth/me").session(session)).hasStatusOk()
				.bodyJson().extractingPath("$.username").isEqualTo("admin");

		assertThat(mvc.post().uri("/api/auth/logout").session(session).with(csrf())).hasStatus(204);
		assertThat(session.isInvalid()).isTrue();
	}

	@Test
	void wrongNameAndWrongPasswordLookTheSame() throws Exception {
		MvcTestResult wrongPassword = login("admin", "sai", "10.0.0.2");
		MvcTestResult wrongName = login("khach", "mat-khau-thu", "10.0.0.2");
		assertThat(wrongPassword).hasStatus(401);
		assertThat(wrongName).hasStatus(401);
		assertThat(wrongName.getResponse().getContentAsString())
				.isEqualTo(wrongPassword.getResponse().getContentAsString());
	}

	@Test
	void everyAdminAddressIsRefusedWithoutASession() {
		assertThat(mvc.get().uri("/api/admin/books")).hasStatus(401);
		assertThat(mvc.post().uri("/api/admin/books").with(csrf())).hasStatus(401);
		assertThat(mvc.delete().uri("/api/admin/anything/else").with(csrf())).hasStatus(401);
	}

	@Test
	void changesNeedTheCrossSiteToken() {
		assertThat(mvc.post().uri("/api/auth/login").param("username", "admin").param("password", "mat-khau-thu"))
				.hasStatus(403);
	}

	@Test
	void repeatedFailuresAreSlowedForThatAddressOnly() {
		for (int i = 0; i < 3; i++) {
			assertThat(login("admin", "sai", "10.0.0.3")).hasStatus(401);
		}
		assertThat(login("admin", "mat-khau-thu", "10.0.0.3")).hasStatus(429).headers().containsHeader("Retry-After");
		assertThat(login("admin", "mat-khau-thu", "10.0.0.4")).hasStatus(204);
	}

	private MvcTestResult login(String username, String password, String address) {
		return mvc.post().uri("/api/auth/login").param("username", username).param("password", password)
				.with(csrf()).with(request -> {
					request.setRemoteAddr(address);
					return request;
				}).exchange();
	}
}
