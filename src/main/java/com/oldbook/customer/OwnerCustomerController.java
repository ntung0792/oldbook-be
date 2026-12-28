package com.oldbook.customer;

import java.time.Instant;
import java.util.List;

import com.oldbook.common.ApiException;
import com.oldbook.common.PhoneNumber;
import com.oldbook.common.Text;
import com.oldbook.customer.AccountController.Address;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The owner sees the customer accounts, helps with a forgotten password, or disables an account. The orders of a
 * customer come from the order search.
 */
@RestController
@RequestMapping("/api/admin/customers")
class OwnerCustomerController {

	/** @param q part of a name, nickname, phone number or email address. Missing finds everyone. */
	record CustomerFilter(@Size(max = 100) String q, @NotNull @Min(1) @Max(100_000) Integer page) {

		CustomerFilter {
			q = Text.clean(q);
		}
	}

	record CustomerList(@NotNull List<CustomerRow> customers, @NotNull Long total, @NotNull Integer pages) {
	}

	/**
	 * @param phone missing when the account was created with Google
	 * @param email saved by the customer and used to sign in, like the nickname
	 * @param emailVerified whether the customer proved that the address is theirs
	 * @param contactPhone only for an account without the other number. Nobody checked that it belongs to the customer.
	 * @param googleEmail can be missing although a Google account is linked
	 * @param orders how many orders were placed with the account
	 */
	record CustomerRow(@NotNull Long id, @NotNull String name, String phone, String email,
			@NotNull Boolean emailVerified, String nickname, String contactPhone, @NotNull Boolean googleLinked, String googleEmail, @NotNull Instant registeredAt,
			@NotNull Integer orders, @NotNull Boolean disabled) {
	}

	/**
	 * @param email see CustomerRow, also for the contact number
	 * @param address missing when the customer has not saved one
	 */
	record CustomerDetails(@NotNull Long id, @NotNull String name, String phone, String email,
			@NotNull Boolean emailVerified, String nickname, String contactPhone, @NotNull Boolean googleLinked, String googleEmail, Address address,
			@NotNull Instant registeredAt, @NotNull Boolean disabled) {
	}

	/** One of the two. The phone number counts when both are given. */
	record CustomerSearch(@Size(max = 100) String phone, @Size(max = 320) String email) {

		CustomerSearch {
			phone = Text.clean(phone);
			phone = phone == null ? null : PhoneNumber.normalize(phone);
			email = Text.clean(email);
		}
	}

	/** @param phone missing when the account was created with Google. Then it has no password either. */
	record FoundCustomer(@NotNull Long id, @NotNull String name, String phone, String googleEmail,
			@NotNull Instant registeredAt, @NotNull Boolean disabled) {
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

	/** Newest first. Uses POST, because personal details must not be in the address. */
	@PostMapping("/list")
	CustomerList list(@Valid @RequestBody CustomerFilter input) {
		return customers.list(input.q(), input.page());
	}

	@GetMapping("/{id}")
	CustomerDetails get(@PathVariable long id) {
		return customers.details(id);
	}

	/** Finds one account by its complete phone number or email address. The website before the customer list uses it. */
	@PostMapping("/search")
	FoundCustomer search(@Valid @RequestBody CustomerSearch input) {
		if (input.phone() == null && input.email() == null) {
			throw ApiException.invalid("phone", "REQUIRED");
		}
		return customers.find(input.phone(), input.email());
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
