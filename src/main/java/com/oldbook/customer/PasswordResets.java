package com.oldbook.customer;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
 * Links by email for customers who forgot the password. The emails go out in the background, so the answer to a request
 * never depends on the account. A failed email is tried again for 30 minutes. Later, the customer has moved on.
 */
@Service
class PasswordResets {

	private static final Logger log = LoggerFactory.getLogger(PasswordResets.class);

	private record Waiting(long customerId, UUID request) {
	}

	private final JdbcClient jdbc;
	private final CustomerService customers;
	private final StoreService store;
	private final MailProperties mail;
	private final Mailer mailer;
	private final SecureRandom random = new SecureRandom();

	PasswordResets(JdbcClient jdbc, CustomerService customers, StoreService store, MailProperties mail, Mailer mailer) {
		this.jdbc = jdbc;
		this.customers = customers;
		this.store = store;
		this.mail = mail;
		this.mailer = mailer;
	}

	boolean areOn() {
		return mail.enabled();
	}

	/** Nothing happens when there is no such account. An earlier link stops working. */
	void request(Optional<Long> id) {
		jdbc.sql("""
				INSERT INTO password_reset (customer_id) SELECT id FROM customer WHERE id = :id
				ON CONFLICT (customer_id) DO UPDATE SET request = DEFAULT, created_at = DEFAULT, attempts = DEFAULT,
				    next_attempt_at = DEFAULT, token_hash = NULL, valid_until = NULL
				""").param("id", id.orElse(0L)).update();
	}

	/** Changes the password with the secret from an email. It works once. */
	@Transactional
	void use(String token, String newPassword) {
		// The account is locked first, in the same sequence as everywhere else.
		long id = jdbc.sql("""
				SELECT id FROM customer
				WHERE id = (SELECT customer_id FROM password_reset WHERE token_hash = :hash)
				  AND password_hash IS NOT NULL AND temporary_until IS NULL AND disabled_at IS NULL FOR UPDATE
				""").param("hash", hash(token)).query(Long.class).optional().orElseThrow(PasswordResets::expired);
		int found = jdbc.sql("DELETE FROM password_reset WHERE token_hash = :hash AND valid_until > now()")
				.param("hash", hash(token)).update();
		if (found == 0) {
			throw expired();
		}
		customers.resetPassword(id, newPassword);
	}

	private static ApiException expired() {
		return new ApiException(HttpStatus.GONE, "RESET_LINK_EXPIRED");
	}

	/** Stops at the first failure, because the mail service is probably away. The next run continues. */
	@Scheduled(initialDelayString = "${mail.check-every}", fixedDelayString = "${mail.check-every}")
	void sendWaiting() {
		if (!mail.enabled()) {
			return;
		}
		jdbc.sql("""
				DELETE FROM password_reset
				WHERE created_at < now() - interval '30 minutes' AND coalesce(valid_until, created_at) < now()
				""").update();
		boolean sent = true;
		while (sent) {
			sent = takeNext().map(this::send).orElse(false);
		}
	}

	/** If the server stops before the email is sent, it is due again after 2 minutes. */
	private Optional<Waiting> takeNext() {
		return jdbc.sql("""
				UPDATE password_reset SET attempts = attempts + 1, next_attempt_at = now() + interval '2 minutes'
				WHERE customer_id = (
				    SELECT customer_id FROM password_reset
				    WHERE next_attempt_at <= now() AND created_at > now() - interval '30 minutes'
				    ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED)
				RETURNING customer_id, request
				""").query(Waiting.class).optional();
	}

	/** Returns false when it failed. */
	private boolean send(Waiting waiting) {
		try {
			Optional<String> address = customers.emailForReset(waiting.customerId());
			if (address.isPresent()) {
				mailer.send(address.get(), store.settings().name(), write(waiting));
			}
		}
		catch (Exception e) {
			// Messages are left out because they can contain the address.
			log.warn("An email to reset a password was not sent: {}", types(e));
			return false;
		}
		jdbc.sql("UPDATE password_reset SET next_attempt_at = NULL WHERE request = :request")
				.param("request", waiting.request()).update();
		return true;
	}

	/** Every attempt gets a new secret, because only its hash is kept. */
	private EmailText write(Waiting waiting) {
		StoreSettings settings = store.settings();
		if (!customers.get(waiting.customerId()).hasPassword()) {
			return PasswordResetEmail.withGoogle(settings, mail.storeUrl());
		}
		byte[] bytes = new byte[32];
		random.nextBytes(bytes);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		// Saved before sending, so the link works as soon as the email arrives.
		jdbc.sql("""
				UPDATE password_reset SET token_hash = :hash, valid_until = now() + interval '30 minutes'
				WHERE request = :request
				""").param("hash", hash(token)).param("request", waiting.request()).update();
		return PasswordResetEmail.withLink(settings, mail.storeUrl(), token);
	}

	private static String types(Throwable e) {
		return Stream.iterate(e, Objects::nonNull, Throwable::getCause).limit(5)
				.map(cause -> cause.getClass().getSimpleName())
				.collect(Collectors.joining(" caused by "));
	}

	private static String hash(String token) {
		try {
			return Base64.getUrlEncoder().withoutPadding().encodeToString(
					MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}
}
