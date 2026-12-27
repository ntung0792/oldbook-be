package com.oldbook.customer;

import java.security.Principal;
import java.util.Optional;

import com.oldbook.common.ApiException;
import com.oldbook.common.Passwords;
import com.oldbook.common.Sessions;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The accounts of customers. */
@Service
public class CustomerService {

	private static final String SESSION_PREFIX = "customer:";

	private record Credentials(long id, String passwordHash) {
	}

	/** The address is complete, or all three parts are missing. */
	record Customer(String name, String phone, String province, String ward, String street) {
	}

	private final JdbcClient jdbc;
	private final Passwords passwords;
	private final Sessions sessions;

	CustomerService(JdbcClient jdbc, Passwords passwords, Sessions sessions) {
		this.jdbc = jdbc;
		this.passwords = passwords;
		this.sessions = sessions;
	}

	/** The name that the sessions of a customer belong to. */
	static String sessionName(long id) {
		return SESSION_PREFIX + id;
	}

	/** Keeps the account until the current transaction ends. Deleting it at the same moment waits, or came first. */
	public void hold(long id) {
		jdbc.sql("SELECT id FROM customer WHERE id = :id FOR KEY SHARE").param("id", id)
				.query(Long.class).optional().orElseThrow(CustomerService::signInRequired);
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

	/** The customer of a session, for everything that a guest cannot do. */
	public long require(Principal session) {
		return signedIn(session).orElseThrow(CustomerService::signInRequired);
	}

	private static ApiException signInRequired() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "SIGN_IN_REQUIRED");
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
				.orElseThrow(CustomerService::phoneTaken);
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

	Customer get(long id) {
		return jdbc.sql("SELECT name, phone, province, ward, street FROM customer WHERE id = :id")
				.param("id", id)
				.query(Customer.class)
				.optional()
				.orElseThrow(CustomerService::signInRequired);
	}

	void changeDetails(long id, String name, String province, String ward, String street) {
		jdbc.sql("""
				UPDATE customer SET name = :name, province = :province, ward = :ward, street = :street WHERE id = :id
				""")
				.param("name", name)
				.param("province", province)
				.param("ward", ward)
				.param("street", street)
				.param("id", id)
				.update();
	}

	/** Changes the number used to sign in. Orders keep the number they were placed with. */
	void changePhone(long id, String phone) {
		try {
			jdbc.sql("UPDATE customer SET phone = :phone WHERE id = :id").param("phone", phone).param("id", id).update();
		}
		catch (DuplicateKeyException e) {
			throw phoneTaken();
		}
	}

	private static ApiException phoneTaken() {
		return ApiException.invalid("phone", "PHONE_TAKEN");
	}

	void checkCurrentPassword(long id, String password) {
		String hash = jdbc.sql("SELECT password_hash FROM customer WHERE id = :id").param("id", id)
				.query(String.class).optional().orElseThrow(CustomerService::signInRequired);
		if (!passwords.matches(password, hash)) {
			throw ApiException.invalid("currentPassword", "INCORRECT");
		}
	}

	/** Changes the password and signs out every other session of this customer. */
	@Transactional
	void changePassword(long id, String newPassword, String currentSessionId) {
		PasswordRules.check("newPassword", newPassword, get(id).phone());
		jdbc.sql("UPDATE customer SET password_hash = :hash WHERE id = :id")
				.param("hash", passwords.hash(newPassword))
				.param("id", id)
				.update();
		sessions.endOthers(sessionName(id), currentSessionId);
	}

	/** Deletes the account and signs the customer out everywhere. The database turns the orders into guest orders. */
	@Transactional
	void delete(long id) {
		jdbc.sql("DELETE FROM customer WHERE id = :id").param("id", id).update();
		sessions.endAll(sessionName(id));
	}
}
