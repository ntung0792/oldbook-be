package com.oldbook.owner;

import java.util.Optional;
import java.util.function.Supplier;

import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.common.VisitorId;
import com.oldbook.signin.CurrentLogin;
import com.oldbook.signin.Person;
import com.oldbook.signin.Role;
import com.oldbook.signin.SignIns;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin")
class OwnerController {

	record SignIn(@NotBlank @Size(max = 100) String username, @NotBlank @Size(max = 200) String password) {
	}

	record PasswordChange(@NotBlank @Size(max = 200) String currentPassword, @NotBlank String newPassword) {
	}

	record SignedIn(String username) {
	}

	private final OwnerService owners;
	private final AttemptLimiter limiter;
	private final VisitorId visitorId;
	private final SignIns signIns;

	OwnerController(OwnerService owners, AttemptLimiter limiter, VisitorId visitorId, SignIns signIns) {
		this.owners = owners;
		this.limiter = limiter;
		this.visitorId = visitorId;
		this.signIns = signIns;
	}

	@PostMapping("/session")
	SignedIn signIn(@Valid @RequestBody SignIn input, HttpServletRequest request, HttpServletResponse response) {
		String checked = limitFailures(request, () -> owners.checkSignIn(input.username(), input.password()));
		signIns.start(Person.OWNER, () -> owners.confirm(checked), response);
		return new SignedIn(input.username());
	}

	/** Replaces both tokens. The website calls this when the access token has expired. */
	@PostMapping("/session/refresh")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void refresh(HttpServletRequest request, HttpServletResponse response) {
		signIns.refresh(true, request, response, owner -> Optional.of(Role.OWNER));
	}

	@GetMapping("/session")
	SignedIn current() {
		return new SignedIn(owners.username());
	}

	@DeleteMapping("/session")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void signOut(@AuthenticationPrincipal CurrentLogin login, HttpServletRequest request,
			HttpServletResponse response) {
		signIns.end(true, login, request, response);
	}

	@DeleteMapping("/sessions")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void signOutEverywhere(HttpServletResponse response) {
		signIns.endEverywhere(Person.OWNER, response);
	}

	@PutMapping("/password")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void changePassword(@Valid @RequestBody PasswordChange input, HttpServletRequest request,
			HttpServletResponse response) {
		limitFailures(request, () -> owners.checkCurrentPassword(input.currentPassword()));
		owners.changePassword(input.newPassword());
		signIns.start(Person.OWNER, () -> Role.OWNER, response);
	}

	private String limitFailures(HttpServletRequest request, Supplier<String> check) {
		return limiter.run(Kind.OWNER_SIGN_IN, visitorId.of(request.getRemoteAddr()), check);
	}
}
