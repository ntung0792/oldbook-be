package com.oldbook.order;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

interface OrderRepository extends JpaRepository<Order, Long> {

	Optional<Order> findByIdempotencyKey(UUID key);

	@EntityGraph(attributePaths = "items")
	Optional<Order> findByCodeAndBrowserHash(String code, String browserHash);

	int countByPhoneAndStatus(String phone, OrderStatus status);
}
