package com.oldbook.customer;

import java.util.Optional;

import com.oldbook.common.ApiException;
import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.common.EmailAddress;
import com.oldbook.common.Text;
import com.oldbook.common.VisitorId;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** For customers who forgot the password. Without emails, only the owner can help. */
@RestController
@RequestMapping("/api/customer/password-reset")
class PasswordResetController {

	/** @param login the phone number, email address or nickname */
	record ResetRequest(@NotNull @Size(max = EmailAddress.MAX_LENGTH) String login) {

		ResetRequest {
			login = Text.clean(login);
		}
	}

	/** @param token the secret from the email */
	record PasswordReset(@NotBlank @Size(max = 100) String token, @NotBlank String newPassword) {
	}

	private final PasswordResets resets;
	private final CustomerService customers;
	private final AttemptLimiter limiter;
	private final VisitorId visitorId;

	PasswordResetController(PasswordResets resets, CustomerService customers, AttemptLimiter limiter,
			VisitorId visitorId) {
		this.resets = resets;
		this.customers = customers;
		this.limiter = limiter;
		this.visitorId = visitorId;
	}

	/** Gives the same answer whether or not there is an account, and whether or not it has an email address. */
	@PostMapping
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void request(@Valid @RequestBody ResetRequest input, HttpServletRequest request) {
		if (!resets.areOn()) {
			throw ApiException.notFound();
		}
		SignInName name = SignInName.of(input.login());
		Optional<Long> id = customers.find(name);
		limiter.count(Kind.PASSWORD_RESET, visitorId.of(request.getRemoteAddr()));
		// Names without an account are counted too, so this reveals nothing.
		limiter.count(Kind.PASSWORD_RESET_ACCOUNT, customers.attemptsFor(id, name));
		resets.request(id);
	}

	@PutMapping
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void use(@Valid @RequestBody PasswordReset input) {
		resets.use(input.token(), input.newPassword());
	}
}
