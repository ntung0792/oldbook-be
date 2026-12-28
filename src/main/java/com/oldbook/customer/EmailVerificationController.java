package com.oldbook.customer;

import com.oldbook.common.ApiException;
import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.signin.CurrentLogin;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Proves that the email address belongs to the signed-in customer. */
@RestController
@RequestMapping("/api/customer/email-verification")
class EmailVerificationController {

	/** @param token the secret from the email */
	record EmailVerification(@NotBlank @Size(max = 100) String token) {
	}

	private final EmailVerifications verifications;
	private final CustomerService customers;
	private final AttemptLimiter limiter;

	EmailVerificationController(EmailVerifications verifications, CustomerService customers, AttemptLimiter limiter) {
		this.verifications = verifications;
		this.customers = customers;
		this.limiter = limiter;
	}

	/** Sends the email again, or for the first time to an address from before addresses were verified. */
	@PostMapping
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void request(@AuthenticationPrincipal CurrentLogin login) {
		if (!verifications.areOn()) {
			throw ApiException.notFound();
		}
		long id = CurrentLogin.customerId(login);
		customers.unverifiedEmail(id).ifPresent(address -> {
			customers.countVerification(id, address);
			customers.askToVerify(id, address);
		});
	}

	@PutMapping
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void use(@Valid @RequestBody EmailVerification input, @AuthenticationPrincipal CurrentLogin login) {
		long id = CurrentLogin.customerId(login);
		limiter.run(Kind.EMAIL_LINK, customers.attemptsFor(id), () -> {
			verifications.use(id, input.token());
			return null;
		});
	}
}
