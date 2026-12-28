package com.oldbook.customer;

import com.oldbook.common.ApiException;
import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.common.PhoneNumber;
import com.oldbook.common.Province;
import com.oldbook.common.Text;
import com.oldbook.common.VisitorId;
import com.oldbook.customer.CustomerService.Customer;
import com.oldbook.signin.CurrentLogin;
import com.oldbook.signin.Person;
import com.oldbook.signin.Role;
import com.oldbook.signin.SignIns;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The account of the signed-in customer. The account always comes from the access token, never from the request. */
@RestController
@RequestMapping("/api/customer")
class AccountController {

	/** @param address missing when the customer has not saved one */
	record Account(@NotNull String name, @NotNull String phone, Address address) {

		static Account of(Customer customer) {
			return new Account(customer.name(), customer.phone(), customer.province() == null ? null
					: new Address(customer.province(), customer.ward(), customer.street()));
		}
	}

	record Address(@NotNull String province, @NotNull String ward, @NotNull String street) {
	}

	/** @param address missing to save no address */
	record AccountInput(@NotNull @Size(min = 2, max = 100) String name, @Valid AddressInput address) {

		AccountInput {
			name = Text.clean(name);
		}
	}

	/** The rules are the same as at checkout, see OrderInput. */
	record AddressInput(@NotNull Province province, @NotNull @Size(max = 100) String ward,
			@NotNull @Size(min = 5, max = 200) String street) {

		AddressInput {
			ward = Text.clean(ward);
			street = Text.clean(street);
		}
	}

	record PhoneChange(@NotNull @Pattern(regexp = PhoneNumber.PATTERN) String phone,
			@NotBlank @Size(max = 200) String currentPassword) {

		PhoneChange {
			phone = Text.clean(phone);
			phone = phone == null ? null : PhoneNumber.normalize(phone);
		}
	}

	/** @param currentPassword missing only when the customer signed in with a temporary password */
	record CustomerPasswordChange(@Size(max = 200) String currentPassword, @NotBlank String newPassword) {
	}

	record AccountDeletion(@NotBlank @Size(max = 200) String currentPassword) {
	}

	private final CustomerService customers;
	private final AttemptLimiter limiter;
	private final VisitorId visitorId;
	private final SignIns signIns;

	AccountController(CustomerService customers, AttemptLimiter limiter, VisitorId visitorId, SignIns signIns) {
		this.customers = customers;
		this.limiter = limiter;
		this.visitorId = visitorId;
		this.signIns = signIns;
	}

	@GetMapping("/account")
	Account get(@AuthenticationPrincipal CurrentLogin login) {
		return Account.of(customers.get(CurrentLogin.customerId(login)));
	}

	@PutMapping("/account")
	Account changeDetails(@Valid @RequestBody AccountInput input, @AuthenticationPrincipal CurrentLogin login) {
		long id = CurrentLogin.customerId(login);
		AddressInput address = input.address();
		if (address == null) {
			customers.changeDetails(id, input.name(), null, null, null);
		}
		else {
			customers.changeDetails(id, input.name(), address.province().displayName(), address.ward(),
					address.street());
		}
		return Account.of(customers.get(id));
	}

	@PutMapping("/phone")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void changePhone(@Valid @RequestBody PhoneChange input, @AuthenticationPrincipal CurrentLogin login,
			HttpServletRequest request) {
		long id = CurrentLogin.customerId(login);
		// A number that is taken counts as a failure too, so nobody can find out which numbers have an account.
		limitFailures(request, () -> {
			customers.checkCurrentPassword(id, input.currentPassword());
			customers.changePhone(id, input.phone());
		});
	}

	/** Signs the customer out everywhere and starts a new login here. */
	@PutMapping("/password")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void changePassword(@Valid @RequestBody CustomerPasswordChange input, @AuthenticationPrincipal CurrentLogin login,
			HttpServletRequest request, HttpServletResponse response) {
		long id = login.person().customerId();
		if (login.role() == Role.PASSWORD_CHANGE) {
			customers.replaceTemporaryPassword(id, input.newPassword());
		}
		else {
			if (input.currentPassword() == null || input.currentPassword().isBlank()) {
				throw ApiException.invalid("currentPassword", "REQUIRED");
			}
			limitFailures(request, () -> customers.checkCurrentPassword(id, input.currentPassword()));
			customers.changePassword(id, input.newPassword());
		}
		signIns.start(Person.customer(id), () -> {
			customers.hold(id);
			return Role.CUSTOMER;
		}, response);
	}

	/** Uses POST, because the password must not be in the address and DELETE has no body. */
	@PostMapping("/account/deletion")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@Valid @RequestBody AccountDeletion input, @AuthenticationPrincipal CurrentLogin login,
			HttpServletRequest request, HttpServletResponse response) {
		long id = CurrentLogin.customerId(login);
		limitFailures(request, () -> customers.checkCurrentPassword(id, input.currentPassword()));
		customers.delete(id);
		signIns.end(false, null, request, response);
	}

	/** Shares its count with sign-in, so a stolen token gives no extra attempts to guess the password. */
	private void limitFailures(HttpServletRequest request, Runnable action) {
		limiter.run(Kind.CUSTOMER_SIGN_IN, visitorId.of(request.getRemoteAddr()), () -> {
			action.run();
			return null;
		});
	}
}
