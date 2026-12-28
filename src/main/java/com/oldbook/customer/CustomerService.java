package com.oldbook.customer;

import java.sql.Types;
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
import org.springframework.transaction.annotation.Propagation;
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
	 * @param accountEmail can be used to sign in, like the nickname
	 * @param emailVerified whether the customer proved that this address is theirs. Addresses from before this check are
	 *        not verified.
	 * @param pendingEmail replaces the other address as soon as the customer verifies it. Until then it opens nothing.
	 * @param contactPhone never used to sign in, because nobody checked it
	 * @param googleEmail can be missing although a Google account is linked
	 */
	record Customer(String name, String phone, String accountEmail, boolean emailVerified, String pendingEmail,
			String nickname, String contactPhone, String province, String ward, String street,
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

	/** The account that the name opens, whether or not it has a password. */
	Optional<Long> find(SignInName name) {
		return jdbc.sql("""
				SELECT id FROM customer WHERE phone = :phone OR account_email = :email OR lower(nickname) = :nickname
				""")
				.paramSource(name)
				.query(Long.class)
				.optional();
	}

	/**
	 * Failed sign-ins are counted under this value. All names of an account share one count, and a name without an
	 * account is counted in the same way.
	 */
	String attemptsFor(Optional<Long> id, SignInName name) {
		return id.map(this::attemptsFor).orElseGet(() -> visitorId.hash("customer-name", name.toString()));
	}

	String attemptsFor(long id) {
		return visitorId.hash("customer-id", String.valueOf(id));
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

	/**
	 * The address for emails about orders. A verified one comes first, then what the customer entered last, and then the
	 * one from Google.
	 */
	public Optional<String> email(long id) {
		Customer customer = get(id);
		return Optional.ofNullable(customer.accountEmail()).filter(email -> customer.emailVerified())
				.or(() -> Optional.ofNullable(customer.pendingEmail()))
				.or(() -> Optional.ofNullable(customer.accountEmail()))
				.or(() -> usableGoogleEmail(customer));
	}

	/**
	 * Where to send the link for a new password. Only an address that is proven to belong to the customer counts, because
	 * the link opens the account. Google's address is proven too. Empty when only the owner can help.
	 */
	Optional<String> emailForReset(long id) {
		return jdbc.sql("SELECT id FROM customer WHERE id = :id AND temporary_until IS NULL AND disabled_at IS NULL")
				.param("id", id).query(Long.class).optional().map(this::get)
				.flatMap(customer -> customer.emailVerified() ? Optional.of(customer.accountEmail())
						: usableGoogleEmail(customer));
	}

	/** The address that the customer still has to verify. */
	Optional<String> unverifiedEmail(long id) {
		Customer customer = get(id);
		return Optional.ofNullable(customer.pendingEmail())
				.or(() -> Optional.ofNullable(customer.accountEmail()).filter(email -> !customer.emailVerified()));
	}

	/** Do not call this inside a transaction. */
	void countVerification(long id, String address) {
		limiter.count(Kind.EMAIL_VERIFICATION, attemptsFor(id));
		countVerification(address);
	}

	/** For an account that does not exist yet. Nobody can use the store to fill the mailbox of someone else. */
	void countVerification(String address) {
		limiter.count(Kind.EMAIL_VERIFICATION_ADDRESS, visitorId.hash("email", address));
	}

	/** The address waits, and an email with a link goes to it. An earlier link stops working. */
	void askToVerify(long id, String address) {
		jdbc.sql("""
				INSERT INTO email_verification (customer_id, address) SELECT id, :address FROM customer WHERE id = :id
				ON CONFLICT (customer_id) DO UPDATE SET address = excluded.address, request = DEFAULT,
				    created_at = DEFAULT, attempts = DEFAULT, next_attempt_at = DEFAULT, token_hash = NULL,
				    valid_until = NULL
				""").param("id", id).param("address", address).update();
	}

	/** Makes other changes of the account wait until the current transaction ends. */
	@Transactional(propagation = Propagation.MANDATORY)
	void lock(long id) {
		jdbc.sql("""
				SELECT id FROM customer WHERE id = :id AND temporary_until IS NULL AND disabled_at IS NULL FOR UPDATE
				""")
				.param("id", id).query(Long.class).optional().orElseThrow(CurrentLogin::signInRequired);
	}

	/** The account opens with this address from now on, and links for a new password go to it. */
	@Transactional(propagation = Propagation.MANDATORY)
	void saveVerifiedEmail(long id, String address) {
		try {
			jdbc.sql("UPDATE customer SET account_email = :address, verified_email = :address WHERE id = :id")
					.param("address", address).param("id", id).update();
		}
		catch (DuplicateKeyException e) {
			// Another account got it at this moment.
			throw new ApiException(HttpStatus.CONFLICT, "EMAIL_TAKEN");
		}
		// A link that was sent to the old address stops working.
		forgetReset(id);
	}

	private static Optional<String> usableGoogleEmail(Customer customer) {
		return Optional.ofNullable(customer.googleEmail())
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

	/**
	 * Creates an account and returns its id. The database makes sure that a phone number or a nickname has only one.
	 *
	 * @param email can be missing, like the nickname. The customer still has to verify it.
	 */
	@Transactional
	long register(String name, String phone, String email, String nickname, String password) {
		long id = jdbc.sql("""
				INSERT INTO customer (name, phone, nickname, password_hash)
				VALUES (:name, :phone, :nickname, :hash) ON CONFLICT DO NOTHING RETURNING id
				""")
				.param("name", name)
				.param("phone", phone)
				.param("nickname", nickname)
				.param("hash", passwords.hash(password))
				.query(Long.class)
				.optional()
				.orElseThrow(() -> taken(0, phone));
		if (email != null) {
			askToVerify(id, email);
		}
		return id;
	}

	/**
	 * Fails in the same way, and takes the same time, whichever detail is wrong.
	 *
	 * @param id empty when the entered name has no account
	 */
	Checked checkSignIn(Optional<Long> id, String password) {
		Credentials found = jdbc.sql("""
				SELECT id, password_hash, temporary_until IS NOT NULL AS temporary,
				       coalesce(temporary_until <= now(), false) AS expired, disabled_at IS NOT NULL AS disabled
				FROM customer WHERE id = :id
				""")
				.param("id", id.orElse(0L))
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
				SELECT name, phone, account_email, coalesce(account_email = verified_email, false) AS email_verified,
				       (SELECT address FROM email_verification v WHERE v.customer_id = customer.id) AS pending_email,
				       nickname, contact_phone, province, ward, street,
				       subject IS NOT NULL AS google_linked, email AS google_email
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
			throw taken(id, phone);
		}
	}

	/** Whether the customer has to verify this address before the account uses it. */
	boolean isNewEmail(long id, String email) {
		Customer customer = get(id);
		return email != null && !email.equals(customer.accountEmail()) && !email.equals(customer.pendingEmail());
	}

	/**
	 * Changes the other names used to sign in. A missing one is removed. A new address waits until it is verified, and the
	 * old one stays until then. A link for a new password that was sent before stops working.
	 */
	@Transactional
	void changeNames(long id, String email, String nickname) {
		try {
			jdbc.sql("""
					UPDATE customer SET nickname = :nickname,
					    account_email = CASE WHEN CAST(:email AS text) IS NOT NULL THEN account_email END WHERE id = :id
					""")
					.param("email", email)
					.param("nickname", nickname)
					.param("id", id)
					.update();
		}
		catch (DuplicateKeyException e) {
			throw ApiException.invalid("nickname", "NICKNAME_TAKEN");
		}
		forgetReset(id);
		if (isNewEmail(id, email)) {
			askToVerify(id, email);
		}
		else {
			// The customer keeps the current address, or wants none.
			jdbc.sql("DELETE FROM email_verification WHERE customer_id = :id AND address IS DISTINCT FROM :email")
					.param("id", id).param("email", email, Types.VARCHAR).update();
		}
	}

	/**
	 * Adds a phone number and a password to an account that was created with Google. Both ways then open it.
	 *
	 * @param subject the Google account that just confirmed this. It must still be linked.
	 */
	void createPassword(long id, String subject, String phone, String password) {
		int changed;
		try {
			changed = jdbc.sql("""
					UPDATE customer SET phone = :phone, password_hash = :hash, contact_phone = NULL
					WHERE id = :id AND password_hash IS NULL AND disabled_at IS NULL AND EXISTS (
					    SELECT 1 FROM external_identity
					    WHERE provider = 'GOOGLE' AND subject = :subject AND customer_id = customer.id)
					""")
					.param("phone", phone)
					.param("hash", passwords.hash(password))
					.param("id", id)
					.param("subject", subject)
					.update();
		}
		catch (DuplicateKeyException e) {
			throw taken(id, phone);
		}
		if (changed == 0) {
			throw CurrentLogin.signInRequired();
		}
	}

	/**
	 * Google's address counts as verified when the customer entered the same one for the account. Call this only after
	 * Google's token was checked: it says that Google verified the address, see GoogleProof.
	 *
	 * @param add also adds it to an account without an address, so the customer can sign in with it and the password
	 */
	void useGoogleEmail(long id, boolean add) {
		usableGoogleEmail(get(id)).ifPresent(email -> {
			try {
				jdbc.sql("""
						WITH verified AS (
						    UPDATE customer SET account_email = lower(:email), verified_email = lower(:email)
						    WHERE id = :id AND password_hash IS NOT NULL
						      AND (account_email IS NULL OR account_email IS DISTINCT FROM verified_email
						          OR account_email <> lower(:email))
						      AND (account_email = lower(:email) OR account_email IS NULL AND :add OR EXISTS (
						          SELECT 1 FROM email_verification
						          WHERE customer_id = customer.id AND address = lower(:email)))
						    RETURNING id),
						forgotten AS (DELETE FROM password_reset USING verified WHERE customer_id = verified.id)
						DELETE FROM email_verification USING verified
						WHERE customer_id = verified.id AND address = lower(:email)
						""")
						.param("email", email)
						.param("add", add)
						.param("id", id)
						.update();
			}
			catch (DuplicateKeyException e) {
				// Another account uses the address already. This one keeps its other names.
			}
		});
	}

	/** Says whether the phone number belongs to another account. Otherwise it is the nickname. */
	private ApiException taken(long id, String phone) {
		return find(new SignInName(phone, "", "")).filter(other -> other != id).isPresent()
				? ApiException.invalid("phone", "PHONE_TAKEN") : ApiException.invalid("nickname", "NICKNAME_TAKEN");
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

	/** Sets the password of a customer who proved with a link by email who they are, and signs them out everywhere. */
	@Transactional
	void resetPassword(long id, String newPassword) {
		changePassword(id, newPassword);
		// The customer may have tried the old password too often.
		limiter.clear(Kind.CUSTOMER_PHONE, attemptsFor(id));
	}

	private void forgetReset(long id) {
		jdbc.sql("DELETE FROM password_reset WHERE customer_id = :id").param("id", id).update();
	}

	private void checkNewPassword(long id, String newPassword) {
		Customer customer = get(id);
		PasswordRules.check("newPassword", newPassword, customer.phone(), customer.accountEmail(),
				customer.pendingEmail(), customer.nickname());
	}

	/** Changes the password and signs the customer out everywhere. */
	@Transactional
	void changePassword(long id, String newPassword) {
		checkNewPassword(id, newPassword);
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
		forgetReset(id);
		logins.endAll(Person.customer(id));
	}

	/** Newest first. A missing text finds everyone. */
	CustomerList list(String text, int page) {
		String cleaned = text == null ? "" : text;
		String matches = """
				FROM customer LEFT JOIN external_identity ON customer_id = customer.id AND provider = 'GOOGLE'
				    LEFT JOIN email_verification v ON v.customer_id = customer.id
				WHERE name_search LIKE :name ESCAPE '!' OR strpos(coalesce(phone, contact_phone), nullif(:phone, '')) > 0
				   OR strpos(lower(email), lower(:text)) > 0 OR strpos(account_email, lower(:text)) > 0
				   OR strpos(address, lower(:text)) > 0 OR strpos(lower(nickname), lower(:text)) > 0
				""";
		Map<String, Object> search = Map.of("name", Text.searchPattern(cleaned), "phone",
				PhoneNumber.normalize(cleaned), "text", cleaned);
		long total = jdbc.sql("SELECT count(*) " + matches).params(search).query(Long.class).single();
		List<CustomerRow> rows = jdbc.sql("""
				SELECT customer.id, name, phone, coalesce(account_email, address) AS email,
				       coalesce(account_email = verified_email, false) AS email_verified, nickname, contact_phone,
				       subject IS NOT NULL AS google_linked, email AS google_email,
				       customer.created_at AS registered_at, disabled_at IS NOT NULL AS disabled,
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
				SELECT name, phone, coalesce(account_email, address) AS account_email,
				       coalesce(account_email = verified_email, false) AS email_verified, nickname, contact_phone,
				       subject IS NOT NULL AS google_linked, email AS google_email, province, ward, street,
				       customer.created_at AS registered_at, disabled_at IS NOT NULL AS disabled
				FROM customer LEFT JOIN external_identity ON customer_id = customer.id AND provider = 'GOOGLE'
				    LEFT JOIN email_verification v ON v.customer_id = customer.id
				WHERE customer.id = :id
				""")
				.param("id", id)
				.query((row, number) -> new CustomerDetails(id, row.getString("name"), row.getString("phone"),
						row.getString("account_email"), row.getBoolean("email_verified"), row.getString("nickname"),
						row.getString("contact_phone"), row.getBoolean("google_linked"), row.getString("google_email"),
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
		String password = TemporaryPassword.create();
		Instant validUntil = jdbc.sql("""
				UPDATE customer SET password_hash = :hash, temporary_until = now() + interval '24 hours'
				WHERE id = :id AND phone IS NOT NULL RETURNING temporary_until
				""")
				.param("hash", passwords.hash(TemporaryPassword.normalize(password)))
				.param("id", id)
				.query((row, number) -> row.getTimestamp("temporary_until").toInstant())
				.optional()
				.orElseThrow(ApiException::notFound);
		forgetReset(id);
		logins.endAll(Person.customer(id));
		limiter.clear(Kind.CUSTOMER_PHONE, attemptsFor(id));
		return new NewTemporaryPassword(password, validUntil);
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
		checkNewPassword(id, newPassword);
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
