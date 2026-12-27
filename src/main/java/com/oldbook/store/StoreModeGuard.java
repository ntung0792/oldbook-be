package com.oldbook.store;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Saves the mode in the database on the first start and refuses to start later in a different mode.
 * This runs before the server accepts requests.
 */
@Component
class StoreModeGuard {

	StoreModeGuard(JdbcClient jdbc, StoreProperties properties) {
		String configured = properties.mode().name();
		jdbc.sql("INSERT INTO store_setting (id, mode) VALUES (1, :mode) ON CONFLICT (id) DO NOTHING")
				.param("mode", configured)
				.update();
		String saved = jdbc.sql("SELECT mode FROM store_setting WHERE id = 1").query(String.class).single();
		if (!saved.equals(configured)) {
			throw new IllegalStateException(
					"STORE_MODE is " + configured + " but this database was installed as " + saved);
		}
	}
}
