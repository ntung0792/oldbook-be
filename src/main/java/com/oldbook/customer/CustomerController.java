package com.oldbook.customer;

import java.security.Principal;

import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.common.PhoneNumber;
import com.oldbook.common.Sessions;
import com.oldbook.common.Text;
import com.oldbook.common.VisitorId;
import com.oldbook.customer.CustomerService.SignedIn;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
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
	private final Sessions sessions;

	CustomerController(CustomerService customers, AttemptLimiter limiter, VisitorId visitorId, Sessions sessions) {
		this.customers = customers;
		this.limiter = limiter;
		this.visitorId = visitorId;
		this.sessions = sessions;
	}

	@PostMapping("/account")
	@ResponseStatus(HttpStatus.CREATED)
	CustomerSession register(@Valid @RequestBody Registration input, HttpServletRequest request,
			HttpServletResponse response) {
		PasswordRules.check("password", input.password(), input.phone());
		limiter.count(Kind.REGISTRATION, visitorId.of(request.getRemoteAddr()));
		long id = customers.register(input.name(), input.phone(), input.password());
		return start(new SignedIn(id, false), request, response);
	}

	@PostMapping("/session")
	CustomerSession signIn(@Valid @RequestBody CustomerSignIn input, HttpServletRequest request,
			HttpServletResponse response) {
		// The visitor comes first. A blocked visitor must not use up the attempts for a phone number.
		SignedIn customer = limiter.run(Kind.CUSTOMER_SIGN_IN, visitorId.of(request.getRemoteAddr()),
				() -> limiter.run(Kind.CUSTOMER_PHONE, customers.attemptsFor(input.phone()),
						() -> customers.checkSignIn(input.phone(), input.password())));
		return start(customer, request, response);
	}

	/** Also answers guests, so the website can ask without causing an error. */
	@GetMapping("/session")
	CustomerSession current(Principal session) {
		return customers.signedIn(session)
				.map(customer -> new CustomerSession(true, customer.newPasswordRequired()))
				.orElse(new CustomerSession(false, false));
	}

	@DeleteMapping("/session")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void signOut(HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		if (session != null) {
			session.invalidate();
		}
	}

	private CustomerSession start(SignedIn customer, HttpServletRequest request, HttpServletResponse response) {
		sessions.start(CustomerService.sessionName(customer.id()),
				customer.newPasswordRequired() ? "PASSWORD_CHANGE" : "CUSTOMER", request, response);
		return new CustomerSession(true, customer.newPasswordRequired());
	}
}
