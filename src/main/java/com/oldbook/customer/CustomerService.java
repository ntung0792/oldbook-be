package com.oldbook.customer;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.oldbook.common.ApiException;
import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.common.EmailAddress;
import com.oldbook.common.Passwords;
import com.oldbook.common.PhoneNumber;
import com.oldbook.common.Text;
import com.oldbook.common.VisitorId;
import com.oldbook.customer.AccountController.Address;
import com.oldbook.customer.OwnerCustomerController.CustomerDetails;
import com.oldbook.customer.OwnerCustomerController.CustomerList;
import com.oldbook.customer.OwnerCustomerController.CustomerRow;
import com.oldbook.customer.OwnerCustomerController.FoundCustomer;
import com.oldbook.customer.OwnerCustomerController.NewTemporaryPassword;
import com.oldbook.signin.CurrentLogin;
import com.oldbook.signin.Logins;
import com.oldbook.signin.Person;
import com.oldbook.signin.Role;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The accounts of customers. */
@Service
public class CustomerService {

	private static final int PAGE_SIZE = 20;

	private record Credentials(long id, String passwordHash, boolean temporary, boolean expired,
			boolean disabled) {
	}

	/** @param passwordHash what the entered password was compared with */
	record Checked(long id, String passwordHash) {
	}

	/**
	 * The address is complete, or all three parts are missing.
	 *
	 * @param phone missing when the account was created with Google. Then it has no password either.
	 * @param contactPhone never used to sign in, because nobody checked it
	 * @param googleEmail can be missing although a Google account is linked
	 */
	record Customer(String name, String phone, String contactPhone, String province, String ward, String street,
			boolean googleLinked, String googleEmail) {

		boolean hasPassword() {
			return phone != null;
		}
	}

	private final JdbcClient jdbc;
	private final Passwords passwords;
	private final Logins logins;
	private final AttemptLimiter limiter;
	private final VisitorId visitorId;

	CustomerService(JdbcClient jdbc, Passwords passwords, Logins logins, AttemptLimiter limiter,
			VisitorId visitorId) {
		this.jdbc = jdbc;
		this.passwords = passwords;
		this.logins = logins;
		this.limiter = limiter;
		this.visitorId = visitorId;
	}

	/** Failed sign-ins for a phone number are counted under this value, whether or not it has an account. */
	String attemptsFor(String phone) {
		return visitorId.hash("customer-phone", phone);
	}

	/**
	 * Keeps the account as it is until the current transaction ends. Deleting or disabling it at the same moment waits,
	 * or came first. Refuses while the account is disabled or the password is a temporary one.
	 */
	public void hold(long id) {
		jdbc.sql("""
				SELECT id FROM customer WHERE id = :id AND temporary_until IS NULL AND disabled_at IS NULL FOR SHARE
				""")
				.param("id", id).query(Long.class).optional().orElseThrow(CurrentLogin::signInRequired);
	}

	/** The address of the linked Google account, if the store can send emails to it. */
	public Optional<String> googleEmail(long id) {
		return Optional.ofNullable(get(id).googleEmail())
				.filter(email -> email.length() <= EmailAddress.MAX_LENGTH && email.matches(EmailAddress.PATTERN));
	}

	/** What the customer may do now. Empty when it is disabled, or it or the temporary password has ended. */
	Optional<Role> currentRole(Person customer) {
		return jdbc.sql("""
				SELECT CASE WHEN temporary_until IS NULL THEN 'CUSTOMER' ELSE 'PASSWORD_CHANGE' END FROM customer
				WHERE id = :id AND disabled_at IS NULL AND (temporary_until IS NULL OR temporary_until > now())
				""")
				.param("id", customer.customerId())
				.query(String.class)
				.optional()
				.map(Role::valueOf);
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
	Checked checkSignIn(String phone, String password) {
		Credentials found = jdbc.sql("""
				SELECT id, password_hash, temporary_until IS NOT NULL AS temporary,
				       coalesce(temporary_until <= now(), false) AS expired, disabled_at IS NOT NULL AS disabled
				FROM customer WHERE phone = :phone
				""")
				.param("phone", phone)
				.query(Credentials.class)
				.optional()
				.orElse(new Credentials(0, null, false, false, false));
		String entered = found.temporary() ? TemporaryPassword.normalize(password) : password;
		if (!passwords.matches(entered, found.passwordHash())) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "SIGN_IN_FAILED");
		}
		// Only someone who knows the password gets here.
		if (found.disabled()) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "ACCOUNT_DISABLED");
		}
		if (found.expired()) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "TEMPORARY_PASSWORD_EXPIRED");
		}
		return new Checked(found.id(), found.passwordHash());
	}

	/** Refuses when the password was replaced since it was checked. A replacement at this moment waits. */
	Role confirm(Checked checked) {
		jdbc.sql("SELECT id FROM customer WHERE id = :id AND password_hash = :hash FOR SHARE")
				.param("id", checked.id())
				.param("hash", checked.passwordHash())
				.query(Long.class)
				.optional()
				.orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "SIGN_IN_FAILED"));
		return currentRole(Person.customer(checked.id())).orElseThrow(CurrentLogin::signInRequired);
	}

	Customer get(long id) {
		return jdbc.sql("""
				SELECT name, phone, contact_phone, province, ward, street, subject IS NOT NULL AS google_linked,
				       email AS google_email
				FROM customer LEFT JOIN external_identity ON customer_id = customer.id AND provider = 'GOOGLE'
				WHERE customer.id = :id
				""")
				.param("id", id)
				.query(Customer.class)
				.optional()
				.orElseThrow(CurrentLogin::signInRequired);
	}

	/** Saves the contact number only for an account without a phone number to sign in with. */
	void changeDetails(long id, String name, String contactPhone, String province, String ward, String street) {
		jdbc.sql("""
				UPDATE customer SET name = :name, province = :province, ward = :ward, street = :street,
				       contact_phone = CASE WHEN phone IS NULL THEN CAST(:contactPhone AS text) END
				WHERE id = :id
				""")
				.param("name", name)
				.param("contactPhone", contactPhone)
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

	/** Also refuses when the account has no password. Returns the hash it compared. */
	String checkCurrentPassword(long id, String password) {
		// Empty for an account without a password.
		String hash = jdbc.sql("SELECT coalesce(password_hash, '') FROM customer WHERE id = :id").param("id", id)
				.query(String.class).optional().orElseThrow(CurrentLogin::signInRequired);
		if (!passwords.matches(password, hash.isEmpty() ? null : hash)) {
			throw ApiException.invalid("currentPassword", "INCORRECT");
		}
		return hash;
	}

	/** Changes the password and signs the customer out everywhere. */
	@Transactional
	void changePassword(long id, String newPassword) {
		PasswordRules.check("newPassword", newPassword, get(id).phone());
		// The owner may have disabled the account or created a temporary password since the current one was checked.
		int changed = jdbc.sql("""
				UPDATE customer SET password_hash = :hash
				WHERE id = :id AND temporary_until IS NULL AND disabled_at IS NULL
				""")
				.param("hash", passwords.hash(newPassword))
				.param("id", id)
				.update();
		if (changed == 0) {
			throw CurrentLogin.signInRequired();
		}
		logins.endAll(Person.customer(id));
	}

	/** Newest first. A missing text finds everyone. */
	CustomerList list(String text, int page) {
		String cleaned = text == null ? "" : text;
		String matches = """
				FROM customer LEFT JOIN external_identity ON customer_id = customer.id AND provider = 'GOOGLE'
				WHERE name_search LIKE :name ESCAPE '!' OR strpos(coalesce(phone, contact_phone), nullif(:phone, '')) > 0
				   OR strpos(lower(email), lower(:text)) > 0
				""";
		Map<String, Object> search = Map.of("name", Text.searchPattern(cleaned), "phone",
				PhoneNumber.normalize(cleaned), "text", cleaned);
		long total = jdbc.sql("SELECT count(*) " + matches).params(search).query(Long.class).single();
		List<CustomerRow> rows = jdbc.sql("""
				SELECT customer.id, name, phone, contact_phone, subject IS NOT NULL AS google_linked,
				       email AS google_email, customer.created_at AS registered_at, disabled_at IS NOT NULL AS disabled,
				       (SELECT count(*) FROM orders WHERE orders.customer_id = customer.id) AS orders
				""" + matches + "ORDER BY customer.created_at DESC, customer.id DESC LIMIT :size OFFSET :skipped")
				.params(search)
				.param("size", PAGE_SIZE)
				.param("skipped", (page - 1) * PAGE_SIZE)
				.query(CustomerRow.class)
				.list();
		return new CustomerList(rows, total, (int) Math.ceilDiv(total, PAGE_SIZE));
	}

	/** Everything the owner may see about one customer. */
	CustomerDetails details(long id) {
		return jdbc.sql("""
				SELECT name, phone, contact_phone, subject IS NOT NULL AS google_linked, email, province, ward, street,
				       customer.created_at AS registered_at, disabled_at IS NOT NULL AS disabled
				FROM customer LEFT JOIN external_identity ON customer_id = customer.id AND provider = 'GOOGLE'
				WHERE customer.id = :id
				""")
				.param("id", id)
				.query((row, number) -> new CustomerDetails(id, row.getString("name"), row.getString("phone"),
						row.getString("contact_phone"), row.getBoolean("google_linked"), row.getString("email"),
						row.getString("province") == null ? null
								: new Address(row.getString("province"), row.getString("ward"), row.getString("street")),
						row.getTimestamp("registered_at").toInstant(), row.getBoolean("disabled")))
				.optional()
				.orElseThrow(ApiException::notFound);
	}

	/**
	 * Finds an account by its complete phone number, or by the email address of its Google account. If an address moved
	 * to another person, the newest account counts.
	 *
	 * @param phone empty to search by email
	 */
	FoundCustomer find(String phone, String email) {
		return jdbc.sql("""
				SELECT id, name, phone, email AS google_email, customer.created_at AS registered_at,
				       disabled_at IS NOT NULL AS disabled
				FROM customer LEFT JOIN external_identity ON customer_id = customer.id AND provider = 'GOOGLE'
				WHERE CASE WHEN CAST(:phone AS text) IS NULL THEN lower(email) = lower(:email) ELSE phone = :phone END
				ORDER BY external_identity.created_at DESC LIMIT 1
				""")
				.param("phone", phone)
				.param("email", email)
				.query(FoundCustomer.class)
				.optional()
				.orElseThrow(ApiException::notFound);
	}

	/** Closes the account and signs the customer out everywhere, or opens it again. Its orders do not change. */
	@Transactional
	void setDisabled(long id, boolean disabled) {
		int changed = jdbc.sql("UPDATE customer SET disabled_at = CASE WHEN :disabled THEN now() END WHERE id = :id")
				.param("disabled", disabled)
				.param("id", id)
				.update();
		if (changed == 0) {
			throw ApiException.notFound();
		}
		if (disabled) {
			logins.endAll(Person.customer(id));
		}
	}

	/**
	 * Replaces the password by a random one for 24 hours, and signs the customer out everywhere. An account without a
	 * phone number has no password, and nobody could call the customer back.
	 */
	@Transactional
	NewTemporaryPassword createTemporaryPassword(long id) {
		record Changed(String phone, Instant temporaryUntil) {
		}
		String password = TemporaryPassword.create();
		Changed customer = jdbc.sql("""
				UPDATE customer SET password_hash = :hash, temporary_until = now() + interval '24 hours'
				WHERE id = :id AND phone IS NOT NULL RETURNING phone, temporary_until
				""")
				.param("hash", passwords.hash(TemporaryPassword.normalize(password)))
				.param("id", id)
				.query(Changed.class)
				.optional()
				.orElseThrow(ApiException::notFound);
		logins.endAll(Person.customer(id));
		limiter.clear(Kind.CUSTOMER_PHONE, attemptsFor(customer.phone()));
		return new NewTemporaryPassword(password, customer.temporaryUntil());
	}

	/** Opens the account again with a password that only the customer knows. Signs the customer out everywhere. */
	@Transactional
	void replaceTemporaryPassword(long id, String newPassword) {
		// Locked, so a newer temporary password from the owner either comes first or waits.
		String temporaryHash = jdbc.sql("""
				SELECT password_hash FROM customer
				WHERE id = :id AND temporary_until > now() AND disabled_at IS NULL FOR UPDATE
				""")
				.param("id", id)
				.query(String.class)
				.optional()
				.orElseThrow(CurrentLogin::signInRequired);
		PasswordRules.check("newPassword", newPassword, get(id).phone());
		if (passwords.matches(TemporaryPassword.normalize(newPassword), temporaryHash)) {
			// The owner has seen the temporary password.
			throw ApiException.invalid("newPassword", "TOO_COMMON");
		}
		jdbc.sql("UPDATE customer SET password_hash = :hash, temporary_until = NULL WHERE id = :id")
				.param("hash", passwords.hash(newPassword))
				.param("id", id)
				.update();
		logins.endAll(Person.customer(id));
	}

	/** Deletes the account and signs the customer out everywhere. The database turns the orders into guest orders. */
	@Transactional
	void delete(long id) {
		// Locked first, in the same sequence as everywhere else.
		jdbc.sql("SELECT id FROM customer WHERE id = :id FOR UPDATE").param("id", id).query(Long.class).optional();
		logins.endAll(Person.customer(id));
		jdbc.sql("DELETE FROM customer WHERE id = :id").param("id", id).update();
	}
}
