package com.oldbook.signin;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Nobody but the owner gets into the owner area, whatever cookies they send. */
@IntegrationTest
class OwnerAccessTest {

	private static final List<String> PUBLIC = List.of("POST /api/admin/session", "POST /api/admin/session/refresh");

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	OwnerService owners;

	@Autowired
	SignIns signIns;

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
		Cookie customer = customer();
		List<String> owned = ownerAddresses();
		assertThat(owned).contains("POST /api/admin/orders/search", "PUT /api/admin/settings").hasSizeGreaterThan(15);

		for (String address : owned) {
			expectRefused(address);
			// As the browser sends it, and copied by hand into the owner's cookie.
			expectRefused(address, customer);
			expectRefused(address, new Cookie("owner-access", customer.getValue()));
		}
	}

	/** Taken from the running server, so an address that is added later is checked too. */
	private List<String> ownerAddresses() {
		List<String> result = new ArrayList<>();
		addresses.getHandlerMethods().keySet().forEach(mapping -> {
			for (String path : mapping.getPatternValues()) {
				for (RequestMethod method : mapping.getMethodsCondition().getMethods()) {
					String address = method + " " + path;
					if (path.startsWith("/api/admin") && !PUBLIC.contains(address)) {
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
		// The same token in the customer's cookie is no sign-in, neither as the owner nor as a customer.
		Cookie copied = new Cookie("customer-access", owner.getValue());
		mvc.perform(get("/api/admin/session").cookie(copied)).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/customer/session").cookie(copied))
				.andExpect(status().isOk()).andExpect(jsonPath("$.signedIn").value(false));
	}

	@Test
	void changingTheOwnerPasswordKeepsCustomersSignedIn() throws Exception {
		Cookie customer = customer();
		Cookie owner = signInAsOwner();
		mvc.perform(put("/api/admin/password").cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"currentPassword\":\"a long password\",\"newPassword\":\"another long password\"}"))
				.andExpect(status().isNoContent());
		owners.setOwner("chutiem", "a long password");
		mvc.perform(get("/api/customer/account").cookie(customer)).andExpect(status().isOk());
	}

	/** Signs a new customer in, as after registration. */
	private Cookie customer() {
		jdbc.sql("DELETE FROM customer").update();
		long id = jdbc.sql("""
				INSERT INTO customer (phone, password_hash, name) VALUES ('0900000123', 'none', 'Mẫu') RETURNING id
				""")
				.query(Long.class).single();
		var response = new MockHttpServletResponse();
		signIns.start(Person.customer(id), () -> Role.CUSTOMER, response);
		return response.getCookie("customer-access");
	}

	private Cookie signInAsOwner() throws Exception {
		return mvc.perform(post("/api/admin/session").with(csrf()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"username\":\"chutiem\",\"password\":\"a long password\"}"))
				.andExpect(status().isOk()).andReturn().getResponse().getCookie("owner-access");
	}
}
