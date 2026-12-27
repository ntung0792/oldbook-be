package com.oldbook.order;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

interface OrderRepository extends JpaRepository<Order, Long> {

	Optional<Order> findByIdempotencyKey(UUID key);

	@EntityGraph(attributePaths = "items")
	Optional<Order> findByCodeAndBrowserHash(String code, String browserHash);

	@EntityGraph(attributePaths = "items")
	Optional<Order> findByCodeAndPhone(String code, String phone);

	int countByPhoneAndStatus(String phone, OrderStatus status);
}
