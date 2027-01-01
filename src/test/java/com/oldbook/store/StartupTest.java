package com.oldbook.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.List;

import com.oldbook.OldBookApplication;
import com.oldbook.TestcontainersConfiguration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class StartupTest {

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

	/** Anyone could guess a short key and sign in as the owner. */
	@ParameterizedTest
	@ValueSource(strings = { "", "too short" })
	void refusesAMissingOrShortTokenKey(String key) {
		assertThatThrownBy(() -> start(key).close())
				.hasStackTraceContaining("TOKEN_KEY must be a random secret of at least 32 characters");
	}

	@Test
	void publishesNoMeasurementsWithoutAKey() {
		try (var context = start()) {
			var client = RestClient.create("http://localhost:" + context.getEnvironment().getProperty("local.server.port"));
			for (String key : List.of("", "Bearer ", "Bearer anything")) {
				HttpStatusCode status = client.get().uri("/api/prometheus").header("Authorization", key)
						.exchange((request, response) -> response.getStatusCode());
				assertThat(status).isEqualTo(HttpStatus.UNAUTHORIZED);
			}
		}
	}

	@Test
	void refusesAShortMetricsKey() {
		assertThatThrownBy(() -> start("test-token-key-test-token-key-test", "--METRICS_KEY=too short").close())
				.hasStackTraceContaining("METRICS_KEY must be empty or have at least 32 characters");
	}

	/** Until this version, every store was installed in one of two modes. Both become the same kind of store. */
	@ParameterizedTest
	@ValueSource(strings = { "DEMO", "REAL" })
	void keepsTheSettingsOfAnOlderStore(String mode) {
		var database = new DriverManagerDataSource(databaseUrl, postgres.getUsername(), postgres.getPassword());
		Flyway.configure().dataSource(database).target("20261228110000").load().migrate();
		JdbcClient.create(database).sql("""
				INSERT INTO store_setting (id, mode, name, phone, delivery_fee) VALUES (1, :mode, 'Tiệm A', '0900000000', 25000)
				""").param("mode", mode).update();

		try (var context = start()) {
			assertThat(context.getBean(StoreService.class).settings())
					.isEqualTo(new StoreSettings("Tiệm A", null, "0900000000", null, 25000, 500000, BankDetails.EMPTY, null));
		}
	}

	@Test
	void startsANewStoreWithoutAnyContent() {
		try (var context = start()) {
			JdbcClient jdbc = context.getBean(JdbcClient.class);
			for (String table : List.of("book", "category", "book_photo", "orders", "owner")) {
				assertThat(jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single()).as(table).isZero();
			}
			StoreSettings settings = context.getBean(StoreService.class).settings();
			assertThat(settings.phone()).isNull();
			assertThat(settings.email()).isNull();
			assertThat(settings.isCheckoutOpen()).isFalse();
			assertThat(settings.bank()).isEqualTo(BankDetails.EMPTY);
		}
	}

	private ConfigurableApplicationContext start() {
		return start("test-token-key-test-token-key-test");
	}

	private ConfigurableApplicationContext start(String tokenKey) {
		return start(tokenKey, "--METRICS_KEY=");
	}

	private ConfigurableApplicationContext start(String tokenKey, String metricsKey) {
		return SpringApplication.run(OldBookApplication.class,
				metricsKey,
				"--VISITOR_KEY=test-key-test-key-test-key-test-key",
				"--TOKEN_KEY=" + tokenKey,
				"--PHOTO_DIR=target/test-photos",
				"--DB_URL=" + databaseUrl,
				"--DB_USERNAME=" + postgres.getUsername(),
				"--DB_PASSWORD=" + postgres.getPassword(),
				"--server.port=0");
	}
}
