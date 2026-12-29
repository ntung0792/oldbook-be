package com.oldbook;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
class ServerTest {

	@Autowired
	MockMvc mvc;

	@Test
	void reportsHealthWithoutDetails() throws Exception {
		mvc.perform(get("/api/health"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("UP"))
				.andExpect(jsonPath("$.components").doesNotExist());
	}

	/** They would say UP even without a database. */
	@ParameterizedTest
	@ValueSource(strings = { "liveness", "readiness" })
	void hasOnlyOneHealthAddress(String name) throws Exception {
		mvc.perform(get("/api/health/" + name)).andExpect(status().isNotFound());
	}

	@Test
	void describesItsApi() throws Exception {
		mvc.perform(get("/api/openapi")).andExpect(status().isOk()).andExpect(jsonPath("$.openapi").exists())
				// Who is signed in comes from the cookies, never from a parameter.
				.andExpect(content().string(not(containsString("CurrentLogin"))));
	}

	@Test
	void exposesNoOtherManagementAddress() throws Exception {
		mvc.perform(get("/api/env")).andExpect(status().isNotFound());
	}
}
