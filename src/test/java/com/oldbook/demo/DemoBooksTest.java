package com.oldbook.demo;

import com.oldbook.IntegrationTest;
import com.oldbook.catalog.BookService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class DemoBooksTest {

	@Autowired
	BookService books;
	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	JsonMapper json;

	@Test
	void fillsOnlyACatalogueThatWasNeverUsed() throws Exception {
		jdbc.execute("truncate book restart identity");
		var demo = new DemoBooks(books, jdbc, json);
		demo.run(null);
		assertThat(count("AVAILABLE")).isEqualTo(36);
		assertThat(count("SOLD")).isEqualTo(2);
		assertThat(count("DRAFT")).isEqualTo(1);

		jdbc.update("delete from book");
		demo.run(null);
		assertThat(count("AVAILABLE")).as("an emptied catalogue stays empty").isZero();
	}

	private int count(String status) {
		return jdbc.queryForObject("select count(*) from book where status = ?", Integer.class, status);
	}
}
