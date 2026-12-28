package com.oldbook.order;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface OrderRepository extends JpaRepository<Order, Long> {

	Optional<Order> findByIdempotencyKey(UUID key);

	@EntityGraph(attributePaths = "items")
	Optional<Order> findByCodeAndBrowserHash(String code, String browserHash);

	@EntityGraph(attributePaths = "items")
	Optional<Order> findByCodeAndPhone(String code, String phone);

	Page<Order> findByCustomerId(long customerId, Pageable page);

	@Query("select o.code from Order o where o.customerId = :customerId and o.status in :statuses order by o.id")
	List<String> findCodes(long customerId, Collection<OrderStatus> statuses);

	/** Always asks for the customer too, so an order of someone else is simply not found. */
	@EntityGraph(attributePaths = "items")
	Optional<Order> findByCodeAndCustomerId(String code, long customerId);

	int countByPhoneAndStatus(String phone, OrderStatus status);

	Optional<Order> findByCode(String code);

	/** Other changes to this order wait until the transaction ends. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select o from Order o where o.code = :code")
	Optional<Order> findAndLock(String code);

	/**
	 * Orders whose code or phone number contains the text.
	 *
	 * @param from the first moment to include
	 * @param before the first moment to leave out
	 * @param customerId missing to search the orders of everyone
	 */
	@Query("""
			select o from Order o
			where (locate(:code, o.code) > 0 or locate(:phone, o.phone) > 0)
			  and o.status in :statuses
			  and o.paymentStatus in :payments
			  and o.createdAt >= :from and o.createdAt < :before
			  and (:customerId is null or o.customerId = :customerId)
			""")
	Page<Order> search(String code, String phone, Collection<OrderStatus> statuses,
			Collection<PaymentStatus> payments, Instant from, Instant before, Long customerId, Pageable page);

	int countByStatus(OrderStatus status);
}
