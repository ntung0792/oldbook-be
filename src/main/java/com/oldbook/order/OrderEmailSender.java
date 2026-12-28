package com.oldbook.order;

import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.oldbook.mail.EmailText;
import com.oldbook.mail.Mailer;
import com.oldbook.order.OrderEmails.Kind;
import com.oldbook.store.MailProperties;
import com.oldbook.store.StoreService;
import com.oldbook.store.StoreSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends the waiting emails in the background, so neither customers nor the owner ever wait for the mail service. A failed
 * email is tried again after 1, 4, 9, ... and at most 60 minutes. After 24 hours it counts as failed.
 */
@Component
class OrderEmailSender {

	private static final Logger log = LoggerFactory.getLogger(OrderEmailSender.class);

	private record Waiting(long id, long orderId, Kind kind) {
	}

	private record Letter(String to, String storeName, EmailText text) {
	}

	private final JdbcClient jdbc;
	private final TransactionTemplate transaction;
	private final OrderRepository orders;
	private final StoreService store;
	private final MailProperties mail;
	private final Mailer mailer;

	OrderEmailSender(JdbcClient jdbc, TransactionTemplate transaction, OrderRepository orders, StoreService store,
			MailProperties mail, Mailer mailer) {
		this.jdbc = jdbc;
		this.transaction = transaction;
		this.orders = orders;
		this.store = store;
		this.mail = mail;
		this.mailer = mailer;
	}

	/** Stops at the first failure, because the mail service is probably away. The next run continues. */
	@Scheduled(initialDelayString = "${mail.check-every}", fixedDelayString = "${mail.check-every}")
	void sendWaiting() {
		if (!mail.enabled()) {
			return;
		}
		giveUpOldEmails();
		boolean sent = true;
		while (sent) {
			sent = takeNext().map(this::send).orElse(false);
		}
	}

	private void giveUpOldEmails() {
		int failed = jdbc.sql("""
				UPDATE order_email SET status = 'FAILED'
				WHERE status IN ('WAITING', 'SENDING') AND next_attempt_at <= now()
				  AND created_at < now() - interval '24 hours'
				""").update();
		if (failed > 0) {
			log.warn("{} emails could not be sent for 24 hours. The store no longer tries.", failed);
		}
	}

	/**
	 * Marks an email as being sent, so nobody else sends it too. If the server stops before the email is sent, it is due
	 * again after 5 minutes. The emails of one order go out in the order of their events.
	 */
	private Optional<Waiting> takeNext() {
		return jdbc.sql("""
				UPDATE order_email SET status = 'SENDING', attempts = attempts + 1,
				    next_attempt_at = now() + interval '5 minutes'
				WHERE id = (
				    SELECT id FROM order_email next
				    WHERE status IN ('WAITING', 'SENDING') AND next_attempt_at <= now()
				      AND NOT EXISTS (
				          SELECT FROM order_email earlier
				          WHERE earlier.order_id = next.order_id AND earlier.id < next.id
				            AND earlier.status IN ('WAITING', 'SENDING')
				            AND (earlier.kind = 'NEW_ORDER') = (next.kind = 'NEW_ORDER'))
				    ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED)
				RETURNING id, order_id, kind
				""").query(Waiting.class).optional();
	}

	/** Returns false when it failed. */
	private boolean send(Waiting email) {
		try {
			Letter letter = transaction.execute(status -> write(email));
			if (letter.to() == null) {
				// The owner removed the address in the meantime.
				jdbc.sql("DELETE FROM order_email WHERE id = :id").param("id", email.id()).update();
				return true;
			}
			mailer.send(letter.to(), letter.storeName(), letter.text());
		}
		catch (Exception e) {
			// Messages are left out because they can contain the address.
			log.warn("Email {} ({}) was not sent: {}", email.id(), email.kind(), types(e));
			jdbc.sql("""
					UPDATE order_email SET status = 'WAITING',
					    next_attempt_at = now() + make_interval(mins => least(attempts * attempts, 60))
					WHERE id = :id
					""").param("id", email.id()).update();
			return false;
		}
		jdbc.sql("UPDATE order_email SET status = 'SENT', sent_at = now() WHERE id = :id").param("id", email.id())
				.update();
		return true;
	}

	/** Uses the order as it is now. */
	private Letter write(Waiting email) {
		Order order = orders.findById(email.orderId()).orElseThrow();
		StoreSettings settings = store.settings();
		String to = email.kind() == Kind.NEW_ORDER ? mail.owner() : order.getEmail();
		return new Letter(to, settings.name(), OrderEmailText.of(email.kind(), order, settings, mail.storeUrl()));
	}

	private static String types(Throwable e) {
		return Stream.iterate(e, Objects::nonNull, Throwable::getCause).limit(5)
				.map(cause -> cause.getClass().getSimpleName())
				.collect(Collectors.joining(" caused by "));
	}
}
