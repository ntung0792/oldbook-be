package com.oldbook.customer;

import java.security.Principal;
import java.util.Optional;

import com.oldbook.common.ApiException;
import com.oldbook.common.Passwords;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** The accounts of customers. */
@Service
class CustomerService {

	private static final String SESSION_PREFIX = "customer:";

	private record Credentials(long id, String passwordHash) {
	}

	private final JdbcClient jdbc;
	private final Passwords passwords;

	CustomerService(JdbcClient jdbc, Passwords passwords) {
		this.jdbc = jdbc;
		this.passwords = passwords;
	}

	/** The name that the sessions of a customer belong to. */
	static String sessionName(long id) {
		return SESSION_PREFIX + id;
	}

	/** The customer of a session. Empty for guests, and when the account no longer exists. */
	Optional<Long> signedIn(Principal session) {
		if (session == null || !session.getName().startsWith(SESSION_PREFIX)) {
			return Optional.empty();
		}
		return jdbc.sql("SELECT id FROM customer WHERE id = :id")
				.param("id", Long.valueOf(session.getName().substring(SESSION_PREFIX.length())))
				.query(Long.class)
				.optional();
	}

	/** Creates an account and returns its id. The database makes sure that a phone number has only one. */
	long register(String name, String phone, String password) {
		return jdbc.sql("""
				INSERT INTO customer (name, phone, password_hash) VALUES (:name, :phone, :hash)
				ON CONFLICT (phone) DO NOTHING RETURNING id
				""")
				.param("name", name)
				.param("phone", phone)
				.param("hash", passwords.hash(password))
				.query(Long.class)
				.optional()
				.orElseThrow(() -> ApiException.invalid("phone", "PHONE_TAKEN"));
	}

	/** Returns the id. Fails in the same way, and takes the same time, whichever detail is wrong. */
	long checkSignIn(String phone, String password) {
		Optional<Credentials> found = jdbc.sql("SELECT id, password_hash FROM customer WHERE phone = :phone")
				.param("phone", phone)
				.query(Credentials.class)
				.optional();
		if (!passwords.matches(password, found.map(Credentials::passwordHash).orElse(null))) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "SIGN_IN_FAILED");
		}
		return found.orElseThrow().id();
	}
}
