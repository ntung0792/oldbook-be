package com.oldbook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
class MeasurementsTest {

	@Autowired
	MockMvc mvc;

	private String measurements() throws Exception {
		return mvc.perform(get("/api/prometheus").header("Authorization", "Bearer " + IntegrationTest.METRICS_KEY))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
	}

	@Test
	void measuresRequestsJavaDatabaseConnectionsAndErrors() throws Exception {
		mvc.perform(get("/api/books")).andExpect(status().isOk());
		assertThat(measurements()).contains(
				"http_server_requests_seconds_count{", "uri=\"/api/books\"", "le=\"2.0\"",
				"jvm_memory_used_bytes{", "jvm_memory_usage_after_gc", "jvm_gc_", "jvm_threads_live_threads", "process_cpu_usage",
				"process_start_time_seconds", "hikaricp_connections_active{", "hikaricp_connections_idle{",
				"hikaricp_connections_pending{", "hikaricp_connections_timeout_total{",
				"logback_events_total{level=\"error\"}");
	}

	@Test
	void isClosedWithoutAKey() throws Exception {
		mvc.perform(get("/api/prometheus")).andExpect(status().isUnauthorized())
				.andExpect(content().string(not(containsString("jvm_"))));
	}

	@ParameterizedTest
	@ValueSource(strings = { "Bearer ", "Bearer wrong", IntegrationTest.METRICS_KEY, "Basic " + IntegrationTest.METRICS_KEY })
	void isClosedWithAWrongKey(String header) throws Exception {
		mvc.perform(get("/api/prometheus").header("Authorization", header)).andExpect(status().isUnauthorized())
				.andExpect(content().string(not(containsString("jvm_"))));
	}

	/** Addresses can contain search words, order codes and phone numbers. */
	@Test
	void containsOnlyPatternsOfAddresses() throws Exception {
		mvc.perform(get("/api/books").param("q", "private-word"));
		mvc.perform(get("/api/books/98765432"));
		mvc.perform(get("/api/orders/PRIVATE-CODE"));
		mvc.perform(get("/api/unknown/private-address"));
		mvc.perform(get("/private-address"));
		assertThat(measurements()).contains("uri=\"/api/books/{id}\"")
				.doesNotContainIgnoringCase("private-", "98765432");
	}
}
