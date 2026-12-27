package com.oldbook.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;

import com.oldbook.OldBookApplication;
import com.oldbook.TestcontainersConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class StoreModeStartupTest {

	@Container
	static PostgreSQLContainer postgres = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE);

	private String databaseUrl;

	@BeforeEach
	void createNewDatabase() throws SQLException {
		String name = "store_" + System.nanoTime();
		try (var connection = postgres.createConnection(""); var statement = connection.createStatement()) {
			statement.execute("CREATE DATABASE " + name);
		}
		databaseUrl = "jdbc:postgresql://%s:%d/%s".formatted(postgres.getHost(), postgres.getMappedPort(5432), name);
	}

	@ParameterizedTest
	@ValueSource(strings = { "demo", "real" })
	void startsAgainInTheSameMode(String mode) {
		start(mode).close();
		try (var context = start(mode)) {
			assertThat(context.getBean(StoreProperties.class).mode()).isEqualTo(StoreMode.valueOf(mode.toUpperCase()));
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "production" })
	void refusesAMissingOrInvalidMode(String mode) {
		assertThatThrownBy(() -> start(mode).close()).hasStackTraceContaining("Failed to bind properties under 'store");
	}

	@Test
	void refusesAModeThatDiffersFromTheSavedOne() {
		start("demo").close();
		assertThatThrownBy(() -> start("real").close())
				.hasStackTraceContaining("STORE_MODE is REAL but this database was installed as DEMO");
	}

	private ConfigurableApplicationContext start(String mode) {
		return SpringApplication.run(OldBookApplication.class,
				"--STORE_MODE=" + mode,
				"--VISITOR_KEY=test-key-test-key-test-key-test-key",
				"--PHOTO_DIR=target/test-photos",
				"--DB_URL=" + databaseUrl,
				"--DB_USERNAME=" + postgres.getUsername(),
				"--DB_PASSWORD=" + postgres.getPassword(),
				"--server.port=0");
	}
}
