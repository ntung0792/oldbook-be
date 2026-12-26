package com.oldbook;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class ApplicationStartTest {

	@Autowired
	MockMvcTester mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void startsOnAnEmptyDatabaseAndReportsHealthy() {
		assertThat(mvc.get().uri("/actuator/health")).hasStatusOk()
				.bodyJson().extractingPath("$.status").isEqualTo("UP");
		assertThat(jdbc.queryForObject("select count(*) from pg_extension where extname = 'vector'", Integer.class))
				.isEqualTo(1);
	}
}
