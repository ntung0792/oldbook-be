package com.oldbook.customer;

import java.util.function.Supplier;

import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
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

	record Registration(
			@NotNull @Size(min = 2, max = 100) String name,
			@NotNull @Pattern(regexp = PhoneNumber.PATTERN) String phone,
			@NotBlank String password) {

		Registration {
			name = Text.clean(name);
			phone = Text.clean(phone);
			phone = phone == null ? null : PhoneNumber.normalize(phone);
		}
	}

	/** Any phone number is accepted here. A wrong one only fails to sign in. */
	record CustomerSignIn(@NotNull @Size(max = 100) String phone, @NotBlank @Size(max = 200) String password) {

		CustomerSignIn {
			phone = Text.clean(phone);
			phone = phone == null ? null : PhoneNumber.normalize(phone);
		}
	}

	/** @param newPasswordRequired the customer used a temporary password, and can only set a new one or sign out */
	record CustomerSession(@NotNull Boolean signedIn, @NotNull Boolean newPasswordRequired) {
	}

	private final CustomerService customers;
	private final AttemptLimiter limiter;
	private final VisitorId visitorId;
	private final SignIns signIns;

	CustomerController(CustomerService customers, AttemptLimiter limiter, VisitorId visitorId, SignIns signIns) {
		this.customers = customers;
		this.limiter = limiter;
		this.visitorId = visitorId;
		this.signIns = signIns;
	}

	@PostMapping("/account")
	@ResponseStatus(HttpStatus.CREATED)
	CustomerSession register(@Valid @RequestBody Registration input, HttpServletRequest request,
			HttpServletResponse response) {
		PasswordRules.check("password", input.password(), input.phone());
		limiter.count(Kind.REGISTRATION, visitorId.of(request.getRemoteAddr()));
		long id = customers.register(input.name(), input.phone(), input.password());
		return start(id, () -> Role.CUSTOMER, response);
	}

	@PostMapping("/session")
	CustomerSession signIn(@Valid @RequestBody CustomerSignIn input, HttpServletRequest request,
			HttpServletResponse response) {
		// The visitor comes first. A blocked visitor must not use up the attempts for a phone number.
		Checked customer = limiter.run(Kind.CUSTOMER_SIGN_IN, visitorId.of(request.getRemoteAddr()),
				() -> limiter.run(Kind.CUSTOMER_PHONE, customers.attemptsFor(input.phone()),
						() -> customers.checkSignIn(input.phone(), input.password())));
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
