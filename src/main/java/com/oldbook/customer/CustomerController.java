package com.oldbook.customer;

import java.util.Optional;
import java.util.function.Supplier;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.common.EmailAddress;
import com.oldbook.common.PhoneNumber;
import com.oldbook.common.Text;
import com.oldbook.common.VisitorId;
import com.oldbook.customer.CustomerService.Checked;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Registration and sign-in of customers. */
@RestController
@RequestMapping("/api/customer")
class CustomerController {

	/** @param email can be missing, like the nickname. Both can be used to sign in, the address after it is verified. */
	record Registration(
			@NotNull @Size(min = 2, max = 100) String name,
			@NotNull @Pattern(regexp = PhoneNumber.PATTERN) String phone,
			@Size(max = EmailAddress.MAX_LENGTH) @Pattern(regexp = EmailAddress.PATTERN) String email,
			@Size(min = 3, max = 30) @Pattern(regexp = SignInName.NICKNAME_PATTERN) String nickname,
			@NotBlank String password) {

		Registration {
			name = Text.clean(name);
			phone = Text.clean(phone);
			phone = phone == null ? null : PhoneNumber.normalize(phone);
			email = SignInName.cleanEmail(email);
			nickname = Text.clean(nickname);
		}
	}

	/**
	 * @param login the phone number, email address or nickname. Anything is accepted here, and only fails to sign in.
	 *        The website before nicknames calls it "phone".
	 */
	record CustomerSignIn(@NotNull @Size(max = EmailAddress.MAX_LENGTH) @JsonAlias("phone") String login,
			@NotBlank @Size(max = 200) String password) {

		CustomerSignIn {
			login = Text.clean(login);
		}
	}

	/** @param newPasswordRequired the customer used a temporary password, and can only set a new one or sign out */
	record CustomerSession(@NotNull Boolean signedIn, @NotNull Boolean newPasswordRequired) {
	}

	private final CustomerService customers;
	private final AttemptLimiter limiter;
	private final VisitorId visitorId;
	private final SignIns signIns;
	private final EmailVerifications verifications;

	CustomerController(CustomerService customers, AttemptLimiter limiter, VisitorId visitorId, SignIns signIns,
			EmailVerifications verifications) {
		this.customers = customers;
		this.limiter = limiter;
		this.visitorId = visitorId;
		this.signIns = signIns;
		this.verifications = verifications;
	}

	@PostMapping("/account")
	@ResponseStatus(HttpStatus.CREATED)
	CustomerSession register(@Valid @RequestBody Registration input, HttpServletRequest request,
			HttpServletResponse response) {
		PasswordRules.check("password", input.password(), input.phone(), input.email(), input.nickname());
		if (input.email() != null) {
			verifications.requireOn();
		}
		limiter.count(Kind.REGISTRATION, visitorId.of(request.getRemoteAddr()));
		if (input.email() != null) {
			customers.countVerification(input.email());
		}
		long id = customers.register(input.name(), input.phone(), input.email(), input.nickname(),
				input.password());
		return start(id, () -> Role.CUSTOMER, response);
	}

	@PostMapping("/session")
	CustomerSession signIn(@Valid @RequestBody CustomerSignIn input, HttpServletRequest request,
			HttpServletResponse response) {
		SignInName name = SignInName.of(input.login());
		Optional<Long> id = customers.find(name);
		// The visitor comes first. A blocked visitor must not use up the attempts for an account.
		Checked customer = limiter.run(Kind.CUSTOMER_SIGN_IN, visitorId.of(request.getRemoteAddr()),
				() -> limiter.run(Kind.CUSTOMER_PHONE, customers.attemptsFor(id, name),
						() -> customers.checkSignIn(id, input.password())));
		return start(customer.id(), () -> customers.confirm(customer), response);
	}

	/**
	 * Also answers guests, so the website can ask without causing an error. A customer whose access token has expired
	 * gets SIGN_IN_REQUIRED like everywhere else, which makes the website refresh it.
	 */
	@GetMapping("/session")
	CustomerSession current(@AuthenticationPrincipal CurrentLogin login, HttpServletRequest request) {
		if (login == null && signIns.canRefresh(false, request)) {
			throw CurrentLogin.signInRequired();
		}
		return new CustomerSession(login != null, login != null && login.role() == Role.PASSWORD_CHANGE);
	}

	/** Replaces both tokens. The website calls this when the access token has expired. */
	@PostMapping("/session/refresh")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void refresh(HttpServletRequest request, HttpServletResponse response) {
		signIns.refresh(false, request, response, customers::currentRole);
	}

	@DeleteMapping("/session")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void signOut(@AuthenticationPrincipal CurrentLogin login, HttpServletRequest request,
			HttpServletResponse response) {
		signIns.end(false, login, request, response);
	}

	@DeleteMapping("/sessions")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void signOutEverywhere(@AuthenticationPrincipal CurrentLogin login, HttpServletResponse response) {
		signIns.endEverywhere(login.person(), response);
	}

	private CustomerSession start(long id, Supplier<Role> currentRole, HttpServletResponse response) {
		Role role = signIns.start(Person.customer(id), currentRole, response);
		return new CustomerSession(true, role == Role.PASSWORD_CHANGE);
	}
}
