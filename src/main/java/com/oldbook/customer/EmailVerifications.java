package com.oldbook.customer;

import java.util.Optional;
import java.util.UUID;

import com.oldbook.common.ApiException;
import com.oldbook.mail.EmailText;
import com.oldbook.mail.Mailer;
import com.oldbook.store.MailProperties;
import com.oldbook.store.StoreService;
import com.oldbook.store.StoreSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Links by email that prove that an address belongs to the customer. The emails go out in the background. A failed email is
 * tried again for 30 minutes. Later, the customer can ask for it again.
 */
@Service
class EmailVerifications {

	private static final Logger log = LoggerFactory.getLogger(EmailVerifications.class);

	/** Whether another account uses the address :address, also as the address of its Google account. */
	private static final String TAKEN = """
			(EXISTS (SELECT 1 FROM customer WHERE account_email = :address AND id <> :id)
			 OR EXISTS (SELECT 1 FROM external_identity WHERE lower(email) = :address AND customer_id <> :id))
			""";

	private record Waiting(long customerId, String address, UUID request) {
	}

	private final JdbcClient jdbc;
	private final CustomerService customers;
	private final StoreService store;
	private final MailProperties mail;
	private final Mailer mailer;

	EmailVerifications(JdbcClient jdbc, CustomerService customers, StoreService store, MailProperties mail,
			Mailer mailer) {
		this.jdbc = jdbc;
		this.customers = customers;
		this.store = store;
		this.mail = mail;
		this.mailer = mailer;
	}

	boolean areOn() {
		return mail.enabled();
	}

	/** Without emails, nobody can verify a new address. */
	void requireOn() {
		if (!mail.enabled()) {
			throw ApiException.invalid("email", "UNAVAILABLE");
		}
	}

	/**
	 * Verifies the address with the secret from an email. It works once, and only for the account that asked for it. So
	 * someone who receives the email because of a mistyped address can do nothing with it.
	 */
	@Transactional
	void use(long id, String token) {
		customers.lock(id);
		String address = jdbc.sql("""
				DELETE FROM email_verification
				WHERE customer_id = :id AND token_hash = :hash AND valid_until > now() RETURNING address
				""").param("id", id).param("hash", LinkSecret.hash(token)).query(String.class).optional()
				.orElseThrow(() -> new ApiException(HttpStatus.GONE, "EMAIL_LINK_EXPIRED"));
		// Another account may have got the address since the email was sent.
		if (isTaken(id, address)) {
			throw new ApiException(HttpStatus.CONFLICT, "EMAIL_TAKEN");
		}
		customers.saveVerifiedEmail(id, address);
	}

	private boolean isTaken(long id, String address) {
		return jdbc.sql("SELECT " + TAKEN).param("id", id).param("address", address).query(Boolean.class).single();
	}

	/** Stops at the first failure, because the mail service is probably away. The next run continues. */
	@Scheduled(initialDelayString = "${mail.check-every}", fixedDelayString = "${mail.check-every}")
	void sendWaiting() {
		if (!mail.enabled()) {
			return;
		}
		boolean sent = true;
		while (sent) {
			sent = takeNext().map(this::send).orElse(false);
		}
	}

	/** If the server stops before the email is sent, it is due again after 2 minutes. */
	private Optional<Waiting> takeNext() {
		return jdbc.sql("""
				UPDATE email_verification SET attempts = attempts + 1, next_attempt_at = now() + interval '2 minutes'
				WHERE customer_id = (
				    SELECT customer_id FROM email_verification
				    WHERE next_attempt_at <= now() AND created_at > now() - interval '30 minutes'
				    ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED)
				RETURNING customer_id, address, request
				""").query(Waiting.class).optional();
	}

	/** Returns false when it failed. */
	private boolean send(Waiting waiting) {
		try {
			mailer.send(waiting.address(), store.settings().name(), write(waiting));
		}
		catch (Exception e) {
			// Messages are left out because they can contain the address.
			log.warn("An email to verify an address was not sent: {}", PasswordResets.types(e));
			return false;
		}
		jdbc.sql("UPDATE email_verification SET next_attempt_at = NULL WHERE request = :request")
				.param("request", waiting.request()).update();
		return true;
	}

	/** Every attempt gets a new secret, because only its hash is kept. */
	private EmailText write(Waiting waiting) {
		StoreSettings settings = store.settings();
		if (isTaken(waiting.customerId(), waiting.address())) {
			return VerificationEmail.withoutLink(settings, mail.storeUrl());
		}
		String token = LinkSecret.create();
		// Saved before sending, so the link works as soon as the email arrives.
		jdbc.sql("""
				UPDATE email_verification SET token_hash = :hash, valid_until = now() + interval '24 hours'
				WHERE request = :request
				""").param("hash", LinkSecret.hash(token)).param("request", waiting.request()).update();
		return VerificationEmail.withLink(settings, mail.storeUrl(), token);
	}
}
