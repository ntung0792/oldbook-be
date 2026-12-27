package com.oldbook.order;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.oldbook.order.OrderEvent.Type;
import com.oldbook.store.PaymentMethod;
import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

@Entity
@Table(name = "orders")
class Order {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	private String code;

	@Enumerated(EnumType.STRING)
	private OrderStatus status;

	@Enumerated(EnumType.STRING)
	private PaymentStatus paymentStatus;

	@Enumerated(EnumType.STRING)
	private PaymentMethod paymentMethod;

	private String recipientName;

	private String phone;

	private String province;

	private String ward;

	private String street;

	private String deliveryNote;

	private int deliveryFee;

	private int total;

	private UUID idempotencyKey;

	private String browserHash;

	private Instant createdAt;

	@ElementCollection
	@CollectionTable(name = "order_item", joinColumns = @JoinColumn(name = "order_id"))
	@OrderBy("bookId")
	private List<OrderItem> items = new ArrayList<>();

	@OneToMany(cascade = CascadeType.PERSIST)
	@JoinColumn(name = "order_id", nullable = false, updatable = false)
	@OrderBy("id")
	private List<OrderEvent> events = new ArrayList<>();

	protected Order() {
	}

	Order(String code, OrderInput input, List<OrderItem> items, String browserHash) {
		this.code = code;
		this.status = OrderStatus.NEW;
		this.paymentStatus = PaymentStatus.UNPAID;
		this.paymentMethod = input.paymentMethod();
		this.recipientName = input.recipientName();
		this.phone = input.phone();
		this.province = input.province().displayName();
		this.ward = input.ward();
		this.street = input.street();
		this.deliveryNote = input.deliveryNote();
		this.deliveryFee = input.deliveryFee();
		this.items.addAll(items);
		this.total = getSubtotal() + deliveryFee;
		this.idempotencyKey = input.idempotencyKey();
		this.browserHash = browserHash;
		// PostgreSQL stores microseconds.
		this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
		this.events.add(new OrderEvent(Type.PLACED, createdAt));
	}

	/** An unpaid transfer that the store still waits for. */
	boolean awaitsTransfer() {
		return paymentMethod == PaymentMethod.BANK_TRANSFER && paymentStatus == PaymentStatus.UNPAID
				&& status == OrderStatus.NEW;
	}

	int getSubtotal() {
		return items.stream().mapToInt(item -> item.price() * item.quantity()).sum();
	}

	String getCode() {
		return code;
	}

	OrderStatus getStatus() {
		return status;
	}

	PaymentStatus getPaymentStatus() {
		return paymentStatus;
	}

	PaymentMethod getPaymentMethod() {
		return paymentMethod;
	}

	String getRecipientName() {
		return recipientName;
	}

	String getPhone() {
		return phone;
	}

	String getProvince() {
		return province;
	}

	int getDeliveryFee() {
		return deliveryFee;
	}

	int getTotal() {
		return total;
	}

	String getBrowserHash() {
		return browserHash;
	}

	Instant getCreatedAt() {
		return createdAt;
	}

	List<OrderItem> getItems() {
		return items;
	}
}
