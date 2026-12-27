package com.oldbook.order;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

/** One line in the history of an order. */
@Entity
class OrderEvent {

	enum Type {
		PLACED, PAID, UNPAID, CONFIRMED, SHIPPED, COMPLETED, CANCELLED
	}

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Enumerated(EnumType.STRING)
	private Type type;

	private Instant createdAt;

	protected OrderEvent() {
	}

	OrderEvent(Type type, Instant createdAt) {
		this.type = type;
		this.createdAt = createdAt;
	}

	Type getType() {
		return type;
	}

	Instant getCreatedAt() {
		return createdAt;
	}
}
