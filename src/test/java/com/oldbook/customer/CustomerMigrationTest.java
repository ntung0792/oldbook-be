package com.oldbook.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.oldbook.TestcontainersConfiguration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Adds customer accounts to a store that already has orders. */
@Testcontainers
class CustomerMigrationTest {

	@Container
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE);

	@Test
	void keepsExistingOrdersAsGuestOrders() {
		var database = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
				POSTGRES.getPassword());
		JdbcClient jdbc = JdbcClient.create(database);
		Flyway.configure().dataSource(database).target("20261227213000").load().migrate();
		addOrders(jdbc);
		List<String> before = everything(jdbc);

		Flyway.configure().dataSource(database).load().migrate();

		assertThat(everything(jdbc)).isEqualTo(before).hasSize(15);
		assertThat(jdbc.sql("SELECT count(*) FROM orders WHERE customer_id IS NULL").query(Integer.class).single())
				.isEqualTo(5);
		checkNewRules(jdbc);
	}

	@Test
	void letsCustomersWithAPasswordAndGoogleSignInWithTheirAddress() {
		JdbcClient.create(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
				POSTGRES.getPassword())).sql("CREATE DATABASE names").update();
		var database = new DriverManagerDataSource(
				POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/names"), POSTGRES.getUsername(),
				POSTGRES.getPassword());
		JdbcClient jdbc = JdbcClient.create(database);
		Flyway.configure().dataSource(database).target("20261228220000").load().migrate();
		jdbc.sql("""
				INSERT INTO customer (name, phone, password_hash)
				VALUES ('both', '1', 'h'), ('same 1', '2', 'h'), ('same 2', '3', 'h'), ('odd', '4', 'h'),
				    ('google', NULL, NULL), ('phone', '5', 'h')
				""").update();
		jdbc.sql("""
				INSERT INTO external_identity (provider, subject, customer_id, email)
				SELECT 'GOOGLE', name, id, CASE name WHEN 'both' THEN 'Both@example.com' WHEN 'odd' THEN 'a,b@example.com'
				    WHEN 'google' THEN 'both@example.com' ELSE 'same@example.com' END
				FROM customer WHERE name <> 'phone'
				""").update();

		Flyway.configure().dataSource(database).load().migrate();

		assertThat(jdbc.sql("SELECT name || ' ' || account_email FROM customer WHERE account_email IS NOT NULL")
				.query(String.class).list()).containsExactly("both both@example.com");
		// Being saved is no proof that an address belongs to the customer.
		assertThat(jdbc.sql("SELECT count(verified_email) FROM customer").query(Integer.class).single()).isZero();
	}

	/** One order in each status. */
	private static void addOrders(JdbcClient jdbc) {
		jdbc.sql("INSERT INTO category (name) VALUES ('Văn học')").update();
		jdbc.sql("""
				INSERT INTO book (title, author, category_id, condition, price, quantity, visible, search_text)
				SELECT 'Sách', 'Tác giả', id, 'GOOD', 50000, 3, true, '' FROM category
				""").update();
		jdbc.sql("""
				INSERT INTO orders (code, status, payment_status, payment_method, recipient_name, phone, province, ward,
				    street, delivery_fee, total, idempotency_key, browser_hash, created_at)
				SELECT 'DEMO-' || status, status, 'UNPAID', 'CASH_ON_DELIVERY', 'Mẫu', '0900000123', 'HA_NOI', 'Phường',
				    '12 Đường Mẫu', 30000, 80000, gen_random_uuid(), 'hash', now()
				FROM unnest(ARRAY['NEW', 'CONFIRMED', 'SHIPPED', 'COMPLETED', 'CANCELLED']) status
				""").update();
		jdbc.sql("""
				INSERT INTO order_item (order_id, book_id, title, condition, price, quantity)
				SELECT orders.id, book.id, book.title, book.condition, book.price, 1 FROM orders, book
				""").update();
		jdbc.sql("INSERT INTO order_event (order_id, type, created_at) SELECT id, 'PLACED', created_at FROM orders")
				.update();
	}

	private static List<String> everything(JdbcClient jdbc) {
		return jdbc.sql("""
				SELECT (to_jsonb(o) - ARRAY['customer_id', 'email', 'shipping_code', 'carrier', 'cancel_reason',
				    'free_delivery_from'])::text
				FROM orders o
				UNION ALL SELECT to_jsonb(i)::text FROM order_item i
				UNION ALL SELECT to_jsonb(e)::text FROM order_event e
				ORDER BY 1
				""").query(String.class).list();
	}

	private static void checkNewRules(JdbcClient jdbc) {
		jdbc.sql("INSERT INTO customer (phone, password_hash, name) VALUES ('0900000123', 'hash', 'Mẫu')").update();
		assertThatThrownBy(() -> jdbc.sql("UPDATE customer SET province = 'HA_NOI'").update())
				.isInstanceOf(DataIntegrityViolationException.class);

		jdbc.sql("UPDATE orders SET customer_id = (SELECT id FROM customer) WHERE status = 'NEW'").update();
		jdbc.sql("DELETE FROM customer").update();
		assertThat(jdbc.sql("SELECT count(*) FROM orders WHERE customer_id IS NULL").query(Integer.class).single())
				.isEqualTo(5);
	}
}
