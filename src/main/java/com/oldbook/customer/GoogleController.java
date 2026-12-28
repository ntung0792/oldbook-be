package com.oldbook.customer;

import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.common.VisitorId;
import com.oldbook.customer.CustomerController.CustomerSession;
import com.oldbook.customer.GoogleProof.GoogleUser;
import com.oldbook.signin.CurrentLogin;
import com.oldbook.signin.Person;
import com.oldbook.signin.Role;
import com.oldbook.signin.SignIns;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Customers sign in with Google, or connect it to their account. The owner cannot sign in this way. */
@RestController
@RequestMapping("/api/customer/google")
class GoogleController {

	/** What the website needs to show Google's button. Both are missing when Google sign-in is off. */
	record GoogleButton(String clientId, String nonce) {
	}

	/** @param credential the ID token from Google's button */
	record GoogleSignIn(@NotBlank @Size(max = 5000) String credential) {
	}

	record GoogleLinkInput(@NotBlank @Size(max = 5000) String credential,
			@NotBlank @Size(max = 200) String currentPassword) {
	}

	record GoogleUnlinkInput(@NotBlank @Size(max = 200) String currentPassword) {
	}

	private final GoogleProperties properties;
	private final GoogleProof proof;
	private final GoogleAccounts accounts;
	private final CustomerService customers;
	private final AttemptLimiter limiter;
	private final VisitorId visitorId;
	private final SignIns signIns;

	GoogleController(GoogleProperties properties, GoogleProof proof, GoogleAccounts accounts,
			CustomerService customers, AttemptLimiter limiter, VisitorId visitorId, SignIns signIns) {
		this.properties = properties;
		this.proof = proof;
		this.accounts = accounts;
		this.customers = customers;
		this.limiter = limiter;
		this.visitorId = visitorId;
		this.signIns = signIns;
	}

	@GetMapping
	GoogleButton button(HttpServletRequest request, HttpServletResponse response) {
		return properties.enabled() ? new GoogleButton(properties.clientId(), proof.nonce(request, response))
				: new GoogleButton(null, null);
	}

	/** The first sign-in creates a customer account. */
	@PostMapping("/session")
	CustomerSession signIn(@Valid @RequestBody GoogleSignIn input, HttpServletRequest request,
			HttpServletResponse response) {
		GoogleUser user = proof.check(input.credential(), request);
		long id = accounts.find(user).orElseGet(() -> create(user, request));
		signIns.start(Person.customer(id), () -> accounts.confirm(id, user), response);
		proof.finish(response);
		// Google just verified the address. This also helps accounts from before addresses were verified.
		customers.useGoogleEmail(id, false);
		return new CustomerSession(true, false);
	}

	private long create(GoogleUser user, HttpServletRequest request) {
		limiter.count(Kind.REGISTRATION, visitorId.of(request.getRemoteAddr()));
		try {
			return accounts.create(user);
		}
		catch (DuplicateKeyException e) {
			// Two requests at the same moment. The other one created the account.
			return accounts.find(user).orElseThrow(GoogleProof::failed);
		}
	}

	@PutMapping
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void link(@Valid @RequestBody GoogleLinkInput input, @AuthenticationPrincipal CurrentLogin login,
			HttpServletRequest request, HttpServletResponse response) {
		proof.requireEnabled();
		long id = CurrentLogin.customerId(login);
		String checkedHash = checkPassword(id, input.currentPassword(), request);
		accounts.link(id, checkedHash, proof.check(input.credential(), request));
		proof.finish(response);
		customers.useGoogleEmail(id, true);
	}

	/** Signs the customer out everywhere and starts a new login here. Works while Google sign-in is off, too. */
	@PostMapping("/unlinking")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void unlink(@Valid @RequestBody GoogleUnlinkInput input, @AuthenticationPrincipal CurrentLogin login,
			HttpServletRequest request, HttpServletResponse response) {
		long id = CurrentLogin.customerId(login);
		checkPassword(id, input.currentPassword(), request);
		accounts.unlink(id);
		signIns.start(Person.customer(id), () -> {
			customers.hold(id);
			return Role.CUSTOMER;
		}, response);
	}

	private String checkPassword(long id, String password, HttpServletRequest request) {
		return limiter.run(Kind.CUSTOMER_SIGN_IN, visitorId.of(request.getRemoteAddr()),
				() -> customers.checkCurrentPassword(id, password));
	}
}
