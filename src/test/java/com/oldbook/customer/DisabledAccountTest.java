package com.oldbook.customer;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.jayway.jsonpath.JsonPath;
import com.oldbook.IntegrationTest;
import com.oldbook.common.ApiException;
import com.oldbook.owner.OwnerService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The owner closes the account of a customer, and opens it again. */
@IntegrationTest
class DisabledAccountTest {

	private static final String PHONE = "0900000123";
	private static final String OTHER_PHONE = "0900000456";
	private static final String PASSWORD = "sách cũ hay";

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	OwnerService owners;

	@Autowired
	CustomerService customers;

	Cookie owner;
	MockHttpServletResponse customer;
	MockHttpServletResponse other;

	@BeforeEach
	void prepare() throws Exception {
		clear();
		owners.setOwner("chutiem", "a long password");
		owner = send(post("/api/admin/session"), "{\"username\":\"chutiem\",\"password\":\"a long password\"}")
				.andExpect(status().isOk()).andReturn().getResponse().getCookie("owner-access");
		customer = register(PHONE);
		other = register(OTHER_PHONE);
	}

	@AfterEach
	void clear() {
		for (String table : List.of("attempt", "customer")) {
			jdbc.sql("DELETE FROM " + table).update();
		}
	}

	@Test
	void isForTheOwnerOnly() throws Exception {
		String status = "/api/admin/customers/" + id(OTHER_PHONE) + "/status";
		Cookie access = customer.getCookie("customer-access");
		send(put(status), "{\"disabled\":true}").andExpect(status().isUnauthorized());
		for (Cookie cookie : List.of(access, new Cookie("owner-access", access.getValue()))) {
			send(put(status), "{\"disabled\":true}", cookie).andExpect(status().isUnauthorized());
		}
		signIn(OTHER_PHONE, PASSWORD).andExpect(status().isOk());
	}

	@Test
	void endsEveryLoginOfThisCustomerAtOnce() throws Exception {
		MockHttpServletResponse elsewhere = signIn(PHONE, PASSWORD).andReturn().getResponse();
		change(true).andExpect(status().isNoContent());
		for (MockHttpServletResponse browser : List.of(customer, elsewhere)) {
			openAccount(browser).andExpect(status().isUnauthorized());
			refresh(browser).andExpect(status().isUnauthorized());
		}
		openAccount(other).andExpect(status().isOk());
		refresh(other).andExpect(status().isNoContent());
	}

	@Test
	void tellsOnlySomeoneWhoKnowsThePassword() throws Exception {
		change(true);
		signIn(PHONE, PASSWORD).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
		signIn(PHONE, "wrong password").andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("SIGN_IN_FAILED"));
	}

	@Test
	void opensTheAccountAgainWithTheSamePassword() throws Exception {
		change(true);
		change(true).andExpect(status().isNoContent());
		search().andExpect(jsonPath("$.disabled").value(true));
		change(false).andExpect(status().isNoContent());
		search().andExpect(jsonPath("$.disabled").value(false));
		signIn(PHONE, PASSWORD).andExpect(status().isOk());
		// The logins from before stay ended.
		refresh(customer).andExpect(status().isUnauthorized());
	}

	@Test
	void staysClosedWithATemporaryPassword() throws Exception {
		String create = "/api/admin/customers/" + id(PHONE) + "/temporary-password";
		String before = temporaryPassword(create);
		var limited = signIn(PHONE, before).andExpect(status().isOk()).andReturn().getResponse();
		change(true);
		send(put("/api/customer/password"), "{\"newPassword\":\"another password\"}",
				limited.getCookie("customer-access")).andExpect(status().isUnauthorized());
		for (String password : List.of(before, temporaryPassword(create))) {
			signIn(PHONE, password).andExpect(status().isUnauthorized());
		}
		assertThatThrownBy(() -> customers.replaceTemporaryPassword(id(PHONE), "another password"))
				.isInstanceOf(ApiException.class).hasMessage("SIGN_IN_REQUIRED");
	}

	/** The owner disables the account just after a password was checked. */
	@Test
	void refusesWhatWasAlreadyRunning() throws Exception {
		CustomerService.Checked checked = customers.checkSignIn(customers.find(SignInName.of(PHONE)), PASSWORD);
		long id = id(PHONE);
		change(true);
		assertThatThrownBy(() -> customers.confirm(checked)).hasMessage("SIGN_IN_REQUIRED");
		assertThatThrownBy(() -> customers.changePassword(id, "another password")).hasMessage("SIGN_IN_REQUIRED");
		assertThatThrownBy(() -> customers.hold(id)).hasMessage("SIGN_IN_REQUIRED");
	}

	@Test
	void refusesIncompleteRequestsAndUnknownCustomers() throws Exception {
		send(put("/api/admin/customers/" + id(PHONE) + "/status"), "{}", owner).andExpect(status().isBadRequest());
		send(put("/api/admin/customers/0/status"), "{\"disabled\":true}", owner).andExpect(status().isNotFound());
	}

	private long id(String phone) {
		return jdbc.sql("SELECT id FROM customer WHERE phone = :phone").param("phone", phone).query(Long.class).single();
	}

	private ResultActions change(boolean disabled) throws Exception {
		return send(put("/api/admin/customers/" + id(PHONE) + "/status"), "{\"disabled\":" + disabled + "}", owner);
	}

	private ResultActions search() throws Exception {
		return send(post("/api/admin/customers/search"), "{\"phone\":\"" + PHONE + "\"}", owner)
				.andExpect(status().isOk());
	}

	private String temporaryPassword(String address) throws Exception {
		return JsonPath.read(send(post(address), "", owner).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString(), "$.password");
	}

	private MockHttpServletResponse register(String phone) throws Exception {
		return send(post("/api/customer/account"),
				"{\"name\":\"Mẫu\",\"phone\":\"%s\",\"password\":\"%s\"}".formatted(phone, PASSWORD))
				.andExpect(status().isCreated()).andReturn().getResponse();
	}

	private ResultActions signIn(String phone, String password) throws Exception {
		return send(post("/api/customer/session"),
				"{\"phone\":\"%s\",\"password\":\"%s\"}".formatted(phone, password));
	}

	private ResultActions openAccount(MockHttpServletResponse browser) throws Exception {
		return send(get("/api/customer/account"), "", browser.getCookie("customer-access"));
	}

	private ResultActions refresh(MockHttpServletResponse browser) throws Exception {
		return send(post("/api/customer/session/refresh"), "", browser.getCookie("customer-refresh"));
	}

	private ResultActions send(MockHttpServletRequestBuilder request, String json, Cookie... cookies) throws Exception {
		if (cookies.length > 0) {
			request.cookie(cookies);
		}
		return mvc.perform(request.with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json));
	}
}
