package com.oldbook.customer;

import java.util.Optional;

import com.oldbook.common.ApiException;
import com.oldbook.customer.GoogleProof.GoogleUser;
import com.oldbook.signin.CurrentLogin;
import com.oldbook.signin.Logins;
import com.oldbook.signin.Person;
import com.oldbook.signin.Role;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which Google account belongs to which customer. Only Google's permanent number counts. An email address never finds
 * or connects an account, because it can move to another person.
 */
@Service
class GoogleAccounts {

	/** For a Google account without a usable name. The customer can change it. */
	private static final String NO_NAME = "Khách hàng";

	private final JdbcClient jdbc;
	private final Logins logins;

	GoogleAccounts(JdbcClient jdbc, Logins logins) {
		this.jdbc = jdbc;
		this.logins = logins;
	}

	Optional<Long> find(GoogleUser user) {
		return jdbc.sql("SELECT customer_id FROM external_identity WHERE provider = 'GOOGLE' AND subject = :subject")
				.param("subject", user.subject())
				.query(Long.class)
				.optional();
	}

	/** Creates a customer account. Fails with a DuplicateKeyException when another request just did the same. */
	@Transactional
	long create(GoogleUser user) {
		String name = user.name() == null || user.name().length() < 2 ? NO_NAME : user.name();
		long id = jdbc.sql("INSERT INTO customer (name) VALUES (left(:name, 100)) RETURNING id")
				.param("name", name)
				.query(Long.class)
				.single();
		jdbc.sql("""
				INSERT INTO external_identity (provider, subject, customer_id, email)
				VALUES ('GOOGLE', :subject, :customer, :email)
				""")
				.param("subject", user.subject())
				.param("customer", id)
				.param("email", user.email())
				.update();
		return id;
	}

	/** Checks the account once more while the login starts. Disabling or unlinking it at this moment waits. */
	Role confirm(long id, GoogleUser user) {
		record Account(boolean disabled, boolean temporary, boolean expired) {
		}
		Account account = jdbc.sql("""
				SELECT disabled_at IS NOT NULL AS disabled, temporary_until IS NOT NULL AS temporary,
				       coalesce(temporary_until <= now(), false) AS expired
				FROM customer JOIN external_identity ON customer_id = customer.id
				WHERE customer.id = :id AND provider = 'GOOGLE' AND subject = :subject
				FOR SHARE OF customer
				""")
				.param("id", id)
				.param("subject", user.subject())
				.query(Account.class)
				.optional()
				.orElseThrow(GoogleProof::failed);
		if (account.disabled()) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "ACCOUNT_DISABLED");
		}
		if (account.temporary()) {
			// The owner gave the temporary password to the right person by phone. Google must not be a way around it,
			// because whoever took over the account could have linked their own Google account.
			throw new ApiException(HttpStatus.UNAUTHORIZED,
					account.expired() ? "TEMPORARY_PASSWORD_EXPIRED" : "TEMPORARY_PASSWORD_REQUIRED");
		}
		jdbc.sql("UPDATE external_identity SET email = :email WHERE provider = 'GOOGLE' AND subject = :subject")
				.param("email", user.email())
				.param("subject", user.subject())
				.update();
		return Role.CUSTOMER;
	}

	/** @param checkedHash the password hash that the entered password was compared with */
	@Transactional
	void link(long id, String checkedHash, GoogleUser user) {
		jdbc.sql("""
				SELECT id FROM customer
				WHERE id = :id AND password_hash = :hash AND temporary_until IS NULL AND disabled_at IS NULL FOR SHARE
				""")
				.param("id", id)
				.param("hash", checkedHash)
				.query(Long.class)
				.optional()
				.orElseThrow(CurrentLogin::signInRequired);
		int added = jdbc.sql("""
				INSERT INTO external_identity (provider, subject, customer_id, email)
				VALUES ('GOOGLE', :subject, :customer, :email) ON CONFLICT DO NOTHING
				""")
				.param("subject", user.subject())
				.param("customer", id)
				.param("email", user.email())
				.update();
		if (added == 1) {
			return;
		}
		long owner = find(user)
				.orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "GOOGLE_ALREADY_LINKED"));
		if (owner != id) {
			throw new ApiException(HttpStatus.CONFLICT, "GOOGLE_ACCOUNT_TAKEN");
		}
	}

	/** Also signs the customer out everywhere, because some logins may have started with Google. */
	@Transactional
	void unlink(long id) {
		// Locked first, in the same sequence as everywhere else.
		jdbc.sql("SELECT id FROM customer WHERE id = :id AND password_hash IS NOT NULL FOR UPDATE").param("id", id)
				.query(Long.class).optional().orElseThrow(CurrentLogin::signInRequired);
		jdbc.sql("DELETE FROM external_identity WHERE provider = 'GOOGLE' AND customer_id = :id").param("id", id)
				.update();
		logins.endAll(Person.customer(id));
	}
}
