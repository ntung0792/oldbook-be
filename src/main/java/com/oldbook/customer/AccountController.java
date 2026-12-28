package com.oldbook.customer;

import com.oldbook.common.ApiException;
import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.common.EmailAddress;
import com.oldbook.common.PhoneNumber;
import com.oldbook.common.Province;
import com.oldbook.common.Text;
import com.oldbook.common.VisitorId;
import com.oldbook.customer.CustomerService.Customer;
import com.oldbook.customer.GoogleProof.GoogleUser;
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

	/**
	 * @param phone used to sign in. Missing when the account was created with Google. Then it has no password either.
	 * @param email can be used to sign in, like the nickname
	 * @param emailVerified whether links for a new password go to this address
	 * @param pendingEmail replaces the other address as soon as the customer verifies it
	 * @param contactPhone only for an account without the other number, and only when the customer saved one
	 * @param address missing when the customer has not saved one
	 * @param google missing when no Google account is linked
	 */
	record Account(@NotNull String name, String phone, String email, @NotNull Boolean emailVerified,
			String pendingEmail, String nickname, String contactPhone, Address address, GoogleLink google) {

		static Account of(Customer customer) {
			return new Account(customer.name(), customer.phone(), customer.accountEmail(), customer.emailVerified(),
					customer.pendingEmail(), customer.nickname(), customer.contactPhone(),
					customer.province() == null ? null
							: new Address(customer.province(), customer.ward(), customer.street()),
					customer.googleLinked() ? new GoogleLink(customer.googleEmail()) : null);
		}
	}

	record GoogleLink(String email) {
	}

	record Address(@NotNull String province, @NotNull String ward, @NotNull String street) {
	}

	/**
	 * @param address missing to save no address
	 * @param contactPhone missing to save none. It is ignored when the account has a phone number to sign in with.
	 */
	record AccountInput(@NotNull @Size(min = 2, max = 100) String name, @Valid AddressInput address,
			@Pattern(regexp = PhoneNumber.PATTERN) String contactPhone) {

		AccountInput {
			name = Text.clean(name);
			contactPhone = Text.clean(contactPhone);
			contactPhone = contactPhone == null ? null : PhoneNumber.normalize(contactPhone);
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

	/** @param email missing to remove it, like the nickname */
	record NamesChange(@Size(max = EmailAddress.MAX_LENGTH) @Pattern(regexp = EmailAddress.PATTERN) String email,
			@Size(min = 3, max = 30) @Pattern(regexp = SignInName.NICKNAME_PATTERN) String nickname,
			@NotBlank @Size(max = 200) String currentPassword) {

		NamesChange {
			email = SignInName.cleanEmail(email);
			nickname = Text.clean(nickname);
		}
	}

	/** @param credential the ID token from Google's button */
	record FirstPassword(@NotNull @Pattern(regexp = PhoneNumber.PATTERN) String phone, @NotBlank String newPassword,
			@NotBlank @Size(max = 5000) String credential) {

		FirstPassword {
			phone = Text.clean(phone);
			phone = phone == null ? null : PhoneNumber.normalize(phone);
		}
	}

	/** @param currentPassword missing only when the customer signed in with a temporary password */
	record CustomerPasswordChange(@Size(max = 200) String currentPassword, @NotBlank String newPassword) {
	}

	/** @param credential the ID token from Google's button, for an account without a password */
	record AccountDeletion(@Size(max = 200) String currentPassword, @Size(max = 5000) String credential) {
	}

	private final CustomerService customers;
	private final AttemptLimiter limiter;
	private final VisitorId visitorId;
	private final SignIns signIns;
	private final GoogleProof googleProof;
	private final GoogleAccounts googleAccounts;
	private final EmailVerifications verifications;

	AccountController(CustomerService customers, AttemptLimiter limiter, VisitorId visitorId, SignIns signIns,
			GoogleProof googleProof, GoogleAccounts googleAccounts, EmailVerifications verifications) {
		this.customers = customers;
		this.limiter = limiter;
		this.visitorId = visitorId;
		this.signIns = signIns;
		this.googleProof = googleProof;
		this.googleAccounts = googleAccounts;
		this.verifications = verifications;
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
			customers.changeDetails(id, input.name(), input.contactPhone(), null, null, null);
		}
		else {
			customers.changeDetails(id, input.name(), input.contactPhone(), address.province().displayName(),
					address.ward(), address.street());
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

	/** Changes the email address and the nickname used to sign in. A new address counts only after it is verified. */
	@PutMapping("/names")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void changeNames(@Valid @RequestBody NamesChange input, @AuthenticationPrincipal CurrentLogin login,
			HttpServletRequest request) {
		long id = CurrentLogin.customerId(login);
		limitFailures(request, () -> customers.checkCurrentPassword(id, input.currentPassword()));
		if (customers.isNewEmail(id, input.email())) {
			verifications.requireOn();
			customers.countVerification(id, input.email());
		}
		// A taken nickname counts as a failure, for the same reason as above.
		limitFailures(request, () -> customers.changeNames(id, input.email(), input.nickname()));
	}

	/** Lets a customer who only used Google also sign in with a phone number and a password. */
	@PostMapping("/password")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void createPassword(@Valid @RequestBody FirstPassword input, @AuthenticationPrincipal CurrentLogin login,
			HttpServletRequest request, HttpServletResponse response) {
		long id = CurrentLogin.customerId(login);
		if (customers.get(id).hasPassword()) {
			throw new ApiException(HttpStatus.CONFLICT, "PASSWORD_EXISTS");
		}
		PasswordRules.check("newPassword", input.newPassword(), input.phone());
		GoogleUser user = checkGoogle(id, input.credential(), request);
		// A number that is taken counts as a failure here, too.
		limitFailures(request, () -> customers.createPassword(id, user.subject(), input.phone(), input.newPassword()));
		googleProof.finish(response);
		customers.useGoogleEmail(id, true);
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
			require("currentPassword", input.currentPassword());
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
		if (customers.get(id).hasPassword()) {
			require("currentPassword", input.currentPassword());
			limitFailures(request, () -> customers.checkCurrentPassword(id, input.currentPassword()));
		}
		else {
			require("credential", input.credential());
			checkGoogle(id, input.credential(), request);
			googleProof.finish(response);
		}
		customers.delete(id);
		signIns.end(false, null, request, response);
	}

	/** Refuses another Google account than the linked one. */
	private GoogleUser checkGoogle(long id, String credential, HttpServletRequest request) {
		GoogleUser user = googleProof.check(credential, request);
		if (googleAccounts.find(user).filter(found -> found == id).isEmpty()) {
			throw ApiException.invalid("credential", "OTHER_ACCOUNT");
		}
		return user;
	}

	private static void require(String field, String value) {
		if (value == null || value.isBlank()) {
			throw ApiException.invalid(field, "REQUIRED");
		}
	}

	/** Shares its count with sign-in, so a stolen token gives no extra attempts to guess the password. */
	private void limitFailures(HttpServletRequest request, Runnable action) {
		limiter.run(Kind.CUSTOMER_SIGN_IN, visitorId.of(request.getRemoteAddr()), () -> {
			action.run();
			return null;
		});
	}
}
