package com.oldbook.order;

import java.time.Instant;
import java.util.List;

import com.oldbook.store.MailProperties;
import jakarta.validation.constraints.NotNull;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The emails about orders that were sent or still have to be. They are saved in the transaction that changes the order,
 * so an email exists exactly when its event happened. OrderEmailSender sends them afterwards.
 */
@Component
class OrderEmails {

	/** NEW_ORDER goes to the owner, all others to the customer. */
	enum Kind {
		PLACED, CONFIRMED, SHIPPED, COMPLETED, CANCELLED, NEW_ORDER
	}

	/** RETRYING: at least one attempt has failed, and the store tries again. */
	enum State {
		WAITING, RETRYING, SENT, FAILED
	}

	/** @param sentAt missing until it is sent */
	record OrderEmail(@NotNull Kind kind, @NotNull State state, Instant sentAt) {
	}

	private final JdbcClient jdbc;
	private final MailProperties mail;

	OrderEmails(JdbcClient jdbc, MailProperties mail) {
		this.jdbc = jdbc;
		this.mail = mail;
	}

	boolean areOn() {
		return mail.enabled();
	}

	/** For an order that was just placed. */
	@Transactional(propagation = Propagation.MANDATORY)
	void addForNewOrder(Order order) {
		add(order, Kind.PLACED);
		if (mail.ownerWantsEmails()) {
			insert(order, Kind.NEW_ORDER);
		}
	}

	/** Tells the customer, if there is an address and emails are on. */
	@Transactional(propagation = Propagation.MANDATORY)
	void add(Order order, Kind kind) {
		if (mail.enabled() && order.getEmail() != null) {
			insert(order, kind);
		}
	}

	/** An email that is still waiting will contain the new code anyway, so it is enough. */
	@Transactional(propagation = Propagation.MANDATORY)
	void addForNewShippingCode(Order order) {
		// Locked, so this email cannot be sent with the old code before the new one is saved.
		boolean waiting = !jdbc.sql("""
				SELECT id FROM order_email WHERE order_id = :order AND kind = 'SHIPPED' AND status = 'WAITING' FOR UPDATE
				""").param("order", order.getId()).query(Long.class).list().isEmpty();
		if (!waiting) {
			add(order, Kind.SHIPPED);
		}
	}

	/** Newest first. */
	List<OrderEmail> of(Order order) {
		return jdbc.sql("""
				SELECT kind, sent_at,
				       CASE WHEN status IN ('SENT', 'FAILED') THEN status
				            WHEN attempts > 1 OR attempts = 1 AND status = 'WAITING' THEN 'RETRYING'
				            ELSE 'WAITING' END AS state
				FROM order_email WHERE order_id = :order ORDER BY id DESC
				""").param("order", order.getId()).query(OrderEmail.class).list();
	}

	private void insert(Order order, Kind kind) {
		jdbc.sql("INSERT INTO order_email (order_id, kind) VALUES (:order, :kind)")
				.param("order", order.getId())
				.param("kind", kind.name())
				.update();
	}
}
