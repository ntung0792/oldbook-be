package com.oldbook.customer;

import java.time.Instant;

import com.oldbook.common.PhoneNumber;
import com.oldbook.common.Text;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The owner finds one customer, helps with a forgotten password, or disables the account. There is no list. */
@RestController
@RequestMapping("/api/admin/customers")
class OwnerCustomerController {

	record CustomerSearch(@NotNull @Size(max = 100) String phone) {

		CustomerSearch {
			phone = Text.clean(phone);
			phone = phone == null ? null : PhoneNumber.normalize(phone);
		}
	}

	record FoundCustomer(@NotNull Long id, @NotNull String name, @NotNull String phone, @NotNull Instant registeredAt,
			@NotNull Boolean disabled) {
	}

	record AccountStatus(@NotNull Boolean disabled) {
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

	@PutMapping("/{id}/status")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void changeStatus(@PathVariable long id, @Valid @RequestBody AccountStatus input) {
		customers.setDisabled(id, input.disabled());
	}

	@PostMapping("/{id}/temporary-password")
	NewTemporaryPassword createTemporaryPassword(@PathVariable long id) {
		return customers.createTemporaryPassword(id);
	}
}
