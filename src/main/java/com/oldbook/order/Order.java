package com.oldbook.order;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.oldbook.common.ApiException;
import com.oldbook.order.OrderEvent.Type;
import com.oldbook.store.PaymentMethod;
import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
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
import jakarta.persistence.Version;
import org.hibernate.annotations.BatchSize;
import org.springframework.http.HttpStatus;

@Entity
@Table(name = "orders")
class Order {

	private static final Duration TRANSFER_TIME = Duration.ofHours(48);

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Version
	private int version;

	private String code;

	@Enumerated(EnumType.STRING)
	private OrderStatus status;

	@Enumerated(EnumType.STRING)
	private PaymentStatus paymentStatus;

	@Enumerated(EnumType.STRING)
	private PaymentMethod paymentMethod;

	private String recipientName;

	private String phone;

	/** Missing when the customer entered none. */
	private String email;

	private String province;

	private String ward;

	private String street;

	private String deliveryNote;

	private String ownerNote;

	/** Missing until the order is shipped, and for orders shipped before the code was required. */
	private String shippingCode;

	/** The name of the delivery company, if the owner entered it. */
	private String carrier;

	/** Missing unless the order is cancelled, and for orders cancelled before a reason was required. */
	private String cancelReason;

	private int deliveryFee;

	/** The price of books that made the delivery free. Missing when it was not the reason. */
	private Integer freeDeliveryFrom;

	private int total;

	private UUID idempotencyKey;

	private String browserHash;

	/** Missing for guests. Only the database changes it, when the customer deletes the account. */
	@Column(updatable = false)
	private Long customerId;

	private Instant createdAt;

	@ElementCollection
	@BatchSize(size = 20)
	@CollectionTable(name = "order_item", joinColumns = @JoinColumn(name = "order_id"))
	@OrderBy("bookId")
	private List<OrderItem> items = new ArrayList<>();

	@OneToMany(cascade = CascadeType.PERSIST)
	@JoinColumn(name = "order_id", nullable = false, updatable = false)
	@OrderBy("id")
	private List<OrderEvent> events = new ArrayList<>();

	protected Order() {
	}

	/**
	 * @param email where to send emails about the order. Missing for none.
	 * @param customerId missing for guests
	 */
	Order(String code, OrderInput input, String email, List<OrderItem> items, Integer freeDeliveryFrom,
			String browserHash, Long customerId) {
		this.code = code;
		this.status = OrderStatus.NEW;
		this.paymentStatus = PaymentStatus.UNPAID;
		this.paymentMethod = input.paymentMethod();
		this.recipientName = input.recipientName();
		this.phone = input.phone();
		this.email = email;
		this.province = input.province().displayName();
		this.ward = input.ward();
		this.street = input.street();
		this.deliveryNote = input.deliveryNote();
		this.deliveryFee = input.deliveryFee();
		this.freeDeliveryFrom = freeDeliveryFrom;
		this.items.addAll(items);
		this.total = getSubtotal() + deliveryFee;
		this.idempotencyKey = input.idempotencyKey();
		this.browserHash = browserHash;
		this.customerId = customerId;
		this.createdAt = now();
		this.events.add(new OrderEvent(Type.PLACED, createdAt));
	}

	/**
	 * Moves the order one step forward, or cancels it. Every other change of status is refused.
	 *
	 * @param shippingCode required for shipping, and refused for every other change
	 * @param carrier only for shipping, can be missing
	 * @param cancelReason required for cancelling, and refused for every other change
	 */
	void changeStatus(OrderStatus next, String shippingCode, String carrier, String cancelReason) {
		boolean allowed = switch (next) {
			case NEW -> false;
			case CONFIRMED -> status == OrderStatus.NEW;
			case SHIPPED -> status == OrderStatus.CONFIRMED;
			case COMPLETED -> status == OrderStatus.SHIPPED;
			case CANCELLED -> !isFinal();
		};
		if (!allowed) {
			throw changeNotAllowed();
		}
		boolean needsPayment = next == OrderStatus.COMPLETED
				|| next == OrderStatus.CONFIRMED && paymentMethod == PaymentMethod.BANK_TRANSFER;
		if (needsPayment && paymentStatus == PaymentStatus.UNPAID) {
			throw new ApiException(HttpStatus.CONFLICT, "PAYMENT_REQUIRED");
		}
		if (next == OrderStatus.SHIPPED) {
			if (shippingCode == null) {
				throw ApiException.invalid("shippingCode", "REQUIRED");
			}
			this.shippingCode = shippingCode;
			this.carrier = carrier;
		}
		else if (shippingCode != null || carrier != null) {
			throw ApiException.invalid(shippingCode != null ? "shippingCode" : "carrier", "INVALID");
		}
		if (next == OrderStatus.CANCELLED) {
			if (cancelReason == null) {
				throw ApiException.invalid("cancelReason", "REQUIRED");
			}
			this.cancelReason = cancelReason;
		}
		else if (cancelReason != null) {
			throw ApiException.invalid("cancelReason", "INVALID");
		}
		status = next;
		events.add(new OrderEvent(Type.valueOf(next.name()), now()));
	}

	/** Marks the order as paid, or takes that back. A bank transfer can be taken back only while the order is new. */
	void changePayment(PaymentStatus next) {
		boolean tooLateToUndo = next == PaymentStatus.UNPAID && paymentMethod == PaymentMethod.BANK_TRANSFER
				&& status != OrderStatus.NEW;
		if (next == paymentStatus || isFinal() || tooLateToUndo) {
			throw changeNotAllowed();
		}
		paymentStatus = next;
		events.add(new OrderEvent(next == PaymentStatus.PAID ? Type.PAID : Type.UNPAID, now()));
	}

	/** Possible until the order is shipped. */
	void correctDelivery(DeliveryInput input) {
		if (status != OrderStatus.NEW && status != OrderStatus.CONFIRMED) {
			throw changeNotAllowed();
		}
		recipientName = input.recipientName();
		phone = input.phone();
		email = input.email();
		province = input.province().displayName();
		ward = input.ward();
		street = input.street();
		deliveryNote = input.deliveryNote();
	}

	/** Possible only while the order is on its way. Returns false when nothing is different. */
	boolean correctShipping(String shippingCode, String carrier) {
		if (status != OrderStatus.SHIPPED) {
			throw changeNotAllowed();
		}
		boolean different = !shippingCode.equals(this.shippingCode) || !Objects.equals(carrier, this.carrier);
		this.shippingCode = shippingCode;
		this.carrier = carrier;
		return different;
	}

	/** Only the owner sees this note. It can be changed at any time. */
	void setOwnerNote(String ownerNote) {
		this.ownerNote = ownerNote;
	}

	private boolean isFinal() {
		return status == OrderStatus.COMPLETED || status == OrderStatus.CANCELLED;
	}

	private static ApiException changeNotAllowed() {
		return new ApiException(HttpStatus.CONFLICT, "CHANGE_NOT_ALLOWED");
	}

	/** PostgreSQL stores microseconds. */
	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	/** An unpaid transfer that the store still waits for. */
	boolean awaitsTransfer() {
		return paymentMethod == PaymentMethod.BANK_TRANSFER && paymentStatus == PaymentStatus.UNPAID
				&& status == OrderStatus.NEW;
	}

	boolean isTransferOverdue() {
		return awaitsTransfer() && createdAt.isBefore(Instant.now().minus(TRANSFER_TIME));
	}

	int getSubtotal() {
		return items.stream().mapToInt(item -> item.price() * item.quantity()).sum();
	}

	Long getId() {
		return id;
	}

	int getVersion() {
		return version;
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

	String getEmail() {
		return email;
	}

	String getProvince() {
		return province;
	}

	String getWard() {
		return ward;
	}

	String getStreet() {
		return street;
	}

	String getDeliveryNote() {
		return deliveryNote;
	}

	String getOwnerNote() {
		return ownerNote;
	}

	String getShippingCode() {
		return shippingCode;
	}

	String getCarrier() {
		return carrier;
	}

	String getCancelReason() {
		return cancelReason;
	}

	int getDeliveryFee() {
		return deliveryFee;
	}

	Integer getFreeDeliveryFrom() {
		return freeDeliveryFrom;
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

	/** Oldest first. */
	List<OrderEvent> getEvents() {
		return events;
	}
}
