package com.oldbook.customer;

import java.security.Principal;
import java.time.Instant;
import java.util.Optional;

import com.oldbook.common.ApiException;
import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.common.Passwords;
import com.oldbook.common.Sessions;
import com.oldbook.common.VisitorId;
import com.oldbook.customer.OwnerCustomerController.FoundCustomer;
import com.oldbook.customer.OwnerCustomerController.NewTemporaryPassword;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The accounts of customers. */
@Service
public class CustomerService {

	private static final String SESSION_PREFIX = "customer:";

	private record Credentials(long id, String passwordHash, boolean temporary, boolean expired) {
	}

	/** @param newPasswordRequired the password is a temporary one, so the account stays closed until it is replaced */
	record SignedIn(long id, boolean newPasswordRequired) {
	}

	/** The address is complete, or all three parts are missing. */
	record Customer(String name, String phone, String province, String ward, String street) {
	}

	private final JdbcClient jdbc;
	private final Passwords passwords;
	private final Sessions sessions;
	private final AttemptLimiter limiter;
	private final VisitorId visitorId;

	CustomerService(JdbcClient jdbc, Passwords passwords, Sessions sessions, AttemptLimiter limiter,
			VisitorId visitorId) {
		this.jdbc = jdbc;
		this.passwords = passwords;
		this.sessions = sessions;
		this.limiter = limiter;
		this.visitorId = visitorId;
	}

	/** The name that the sessions of a customer belong to. */
	static String sessionName(long id) {
		return SESSION_PREFIX + id;
	}

	/** Failed sign-ins for a phone number are counted under this value, whether or not it has an account. */
	String attemptsFor(String phone) {
		return visitorId.hash("customer-phone", phone);
	}

	/** Keeps the account until the current transaction ends. Deleting it at the same moment waits, or came first. */
	public void hold(long id) {
		jdbc.sql("SELECT id FROM customer WHERE id = :id FOR KEY SHARE").param("id", id)
				.query(Long.class).optional().orElseThrow(CustomerService::signInRequired);
	}

	/** The customer of a session. Empty for guests, and when the account or the temporary password has ended. */
	Optional<SignedIn> signedIn(Principal session) {
		if (session == null || !session.getName().startsWith(SESSION_PREFIX)) {
			return Optional.empty();
		}
		return jdbc.sql("""
				SELECT id, temporary_until IS NOT NULL AS new_password_required FROM customer
				WHERE id = :id AND (temporary_until IS NULL OR temporary_until > now())
				""")
				.param("id", Long.valueOf(session.getName().substring(SESSION_PREFIX.length())))
				.query(SignedIn.class)
				.optional();
	}

	/** The customer of a session, for everything that a guest cannot do. Refuses a temporary password too. */
	public long require(Principal session) {
		return signedIn(session).filter(customer -> !customer.newPasswordRequired())
				.orElseThrow(CustomerService::signInRequired).id();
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

	/** Fails in the same way, and takes the same time, whichever detail is wrong. */
	SignedIn checkSignIn(String phone, String password) {
		Credentials found = jdbc.sql("""
				SELECT id, password_hash, temporary_until IS NOT NULL AS temporary,
				       coalesce(temporary_until <= now(), false) AS expired
				FROM customer WHERE phone = :phone
				""")
				.param("phone", phone)
				.query(Credentials.class)
				.optional()
				.orElse(new Credentials(0, null, false, false));
		String entered = found.temporary() ? TemporaryPassword.normalize(password) : password;
		if (!passwords.matches(entered, found.passwordHash())) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "SIGN_IN_FAILED");
		}
		if (found.expired()) {
			// Only someone who knows the temporary password gets here.
			throw new ApiException(HttpStatus.UNAUTHORIZED, "TEMPORARY_PASSWORD_EXPIRED");
		}
		return new SignedIn(found.id(), found.temporary());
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
		// The owner may have created a temporary password since the current one was checked. That one wins.
		int changed = jdbc.sql("UPDATE customer SET password_hash = :hash WHERE id = :id AND temporary_until IS NULL")
				.param("hash", passwords.hash(newPassword))
				.param("id", id)
				.update();
		if (changed == 0) {
			throw signInRequired();
		}
		sessions.endOthers(sessionName(id), currentSessionId);
	}

	/** Finds an account by its complete phone number. */
	FoundCustomer find(String phone) {
		return jdbc.sql("SELECT id, name, phone, created_at AS registered_at FROM customer WHERE phone = :phone")
				.param("phone", phone)
				.query(FoundCustomer.class)
				.optional()
				.orElseThrow(ApiException::notFound);
	}

	/** Replaces the password by a random one for 24 hours, and signs the customer out everywhere. */
	@Transactional
	NewTemporaryPassword createTemporaryPassword(long id) {
		record Changed(String phone, Instant temporaryUntil) {
		}
		String password = TemporaryPassword.create();
		Changed customer = jdbc.sql("""
				UPDATE customer SET password_hash = :hash, temporary_until = now() + interval '24 hours'
				WHERE id = :id RETURNING phone, temporary_until
				""")
				.param("hash", passwords.hash(TemporaryPassword.normalize(password)))
				.param("id", id)
				.query(Changed.class)
				.optional()
				.orElseThrow(ApiException::notFound);
		sessions.endAll(sessionName(id));
		limiter.clear(Kind.CUSTOMER_PHONE, attemptsFor(customer.phone()));
		return new NewTemporaryPassword(password, customer.temporaryUntil());
	}

	/** Opens the account again with a password that only the customer knows. Signs out all sessions. Returns the id. */
	@Transactional
	long replaceTemporaryPassword(Principal session, String newPassword) {
		long id = signedIn(session).filter(SignedIn::newPasswordRequired)
				.orElseThrow(CustomerService::signInRequired).id();
		// Locked, so a newer temporary password from the owner either comes first or waits.
		String temporaryHash = jdbc.sql("""
				SELECT password_hash FROM customer WHERE id = :id AND temporary_until > now() FOR UPDATE
				""")
				.param("id", id)
				.query(String.class)
				.optional()
				.orElseThrow(CustomerService::signInRequired);
		PasswordRules.check("newPassword", newPassword, get(id).phone());
		if (passwords.matches(TemporaryPassword.normalize(newPassword), temporaryHash)) {
			// The owner has seen the temporary password.
			throw ApiException.invalid("newPassword", "TOO_COMMON");
		}
		jdbc.sql("UPDATE customer SET password_hash = :hash, temporary_until = NULL WHERE id = :id")
				.param("hash", passwords.hash(newPassword))
				.param("id", id)
				.update();
		sessions.endAll(sessionName(id));
		return id;
	}

	/** Deletes the account and signs the customer out everywhere. The database turns the orders into guest orders. */
	@Transactional
	void delete(long id) {
		jdbc.sql("DELETE FROM customer WHERE id = :id").param("id", id).update();
		sessions.endAll(sessionName(id));
	}
}
