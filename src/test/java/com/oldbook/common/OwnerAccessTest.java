package com.oldbook.common;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;

import com.oldbook.IntegrationTest;
import com.oldbook.owner.OwnerService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.session.web.http.SessionRepositoryFilter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Nobody but the owner gets into the owner area, whatever cookies they send. */
@IntegrationTest
class OwnerAccessTest {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	OwnerService owners;

	@Autowired
	Sessions sessions;

	@Autowired
	SessionRepositoryFilter<?> sessionFilter;

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping addresses;

	@BeforeEach
	void createOwner() {
		jdbc.sql("DELETE FROM attempt").update();
		owners.setOwner("chutiem", "a long password");
	}

	@Test
	void refusesGuestsAndCustomersOnEveryOwnerAddress() throws Exception {
		Cookie customer = customerSession("customer:1");
		List<String> owned = ownerAddresses();
		assertThat(owned).contains("POST /api/admin/orders/search", "PUT /api/admin/settings").hasSizeGreaterThan(15);

		for (String address : owned) {
			expectRefused(address);
			// As the browser sends it, and copied by hand into the owner's cookie.
			expectRefused(address, customer);
			expectRefused(address, new Cookie("owner-session", customer.getValue()));
		}
	}

	/** Taken from the running server, so an address that is added later is checked too. */
	private List<String> ownerAddresses() {
		List<String> result = new ArrayList<>();
		addresses.getHandlerMethods().keySet().forEach(mapping -> {
			for (String path : mapping.getPatternValues()) {
				for (RequestMethod method : mapping.getMethodsCondition().getMethods()) {
					String address = method + " " + path;
					if (path.startsWith("/api/admin") && !address.equals("POST /api/admin/session")) {
						result.add(address);
					}
				}
			}
		});
		return result;
	}

	private void expectRefused(String address, Cookie... cookies) throws Exception {
		String[] parts = address.split(" ");
		var request = MockMvcRequestBuilders.request(HttpMethod.valueOf(parts[0]), parts[1].replaceAll("\\{\\w+}", "1"));
		if (cookies.length > 0) {
			request.cookie(cookies);
		}
		mvc.perform(request.with(csrf()))
				.andExpect(result -> assertThat(result.getResponse().getStatus()).as(address).isEqualTo(401))
				.andExpect(jsonPath("$.code").value("SIGN_IN_REQUIRED"));
	}

	@Test
	void usesTheOwnerCookieOnOwnerAddressesOnly() throws Exception {
		Cookie owner = signInAsOwner();
		assertThat(owner.getPath()).isEqualTo("/api/admin");
		mvc.perform(get("/api/admin/session").cookie(owner)).andExpect(status().isOk());
		// The same session in the customer's cookie is no sign-in as the owner.
		mvc.perform(get("/api/admin/session").cookie(new Cookie("customer-session", owner.getValue())))
				.andExpect(status().isUnauthorized());

		var customerRequest = new MockHttpServletRequest("GET", "/api/orders");
		customerRequest.setCookies(owner);
		sessionFilter.doFilter(customerRequest, new MockHttpServletResponse(), (request, response) ->
				assertThat(((HttpServletRequest) request).getSession(false)).isNull());
	}

	@Test
	void changingTheOwnerPasswordKeepsCustomersSignedIn() throws Exception {
		customerSession("customer:1");
		Cookie owner = signInAsOwner();
		mvc.perform(put("/api/admin/password").cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"currentPassword\":\"a long password\",\"newPassword\":\"another long password\"}"))
				.andExpect(status().isNoContent());
		assertThat(sessionsOf("customer:1")).isEqualTo(1);

		owners.setOwner("chutiem", "a long password");
		assertThat(sessionsOf("customer:1")).isEqualTo(1);
		assertThat(sessionsOf("owner")).isZero();
	}

	@Test
	void endsTheSessionsOfOnePersonOnly() throws Exception {
		customerSession("customer:1");
		customerSession("customer:11");
		sessions.endAll("customer:1");
		assertThat(sessionsOf("customer:1")).isZero();
		assertThat(sessionsOf("customer:11")).isEqualTo(1);
	}

	/** Signs a customer in through the real session filter, on a customer address. */
	private Cookie customerSession(String name) throws Exception {
		sessions.endAll(name);
		var response = new MockHttpServletResponse();
		sessionFilter.doFilter(new MockHttpServletRequest("POST", "/api/customer/session"), response,
				(request, wrapped) -> sessions.start(name, "CUSTOMER",
						(HttpServletRequest) request, (HttpServletResponse) wrapped));
		Cookie cookie = response.getCookie("customer-session");
		assertThat(cookie.getPath()).isEqualTo("/api");
		assertThat(cookie.isHttpOnly()).isTrue();
		assertThat(sessionsOf(name)).isEqualTo(1);
		return cookie;
	}

	private Cookie signInAsOwner() throws Exception {
		return mvc.perform(post("/api/admin/session").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"username\":\"chutiem\",\"password\":\"a long password\"}"))
				.andExpect(status().isOk()).andReturn().getResponse().getCookie("owner-session");
	}

	private int sessionsOf(String name) {
		return jdbc.sql("SELECT count(*) FROM spring_session WHERE principal_name = :name").param("name", name)
				.query(Integer.class).single();
	}
}
