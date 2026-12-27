package com.oldbook.customer;

import java.time.Instant;

import com.oldbook.common.PhoneNumber;
import com.oldbook.common.Text;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The owner helps a customer who forgot the password. There is no list of customers. */
@RestController
@RequestMapping("/api/admin/customers")
class OwnerCustomerController {

	record CustomerSearch(@NotNull @Size(max = 100) String phone) {

		CustomerSearch {
			phone = Text.clean(phone);
			phone = phone == null ? null : PhoneNumber.normalize(phone);
		}
	}

	record FoundCustomer(@NotNull Long id, @NotNull String name, @NotNull String phone, @NotNull Instant registeredAt) {
	}

	/** The only time anyone can read this password. */
	record NewTemporaryPassword(@NotNull String password, @NotNull Instant validUntil) {
	}

	private final CustomerService customers;

	OwnerCustomerController(CustomerService customers) {
		this.customers = customers;
	}

	/** Uses POST, because a phone number must not be in the address. */
	@PostMapping("/search")
	FoundCustomer search(@Valid @RequestBody CustomerSearch input) {
		return customers.find(input.phone());
	}

	@PostMapping("/{id}/temporary-password")
	NewTemporaryPassword createTemporaryPassword(@PathVariable long id) {
		return customers.createTemporaryPassword(id);
	}
}
