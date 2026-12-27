package com.oldbook.owner;

import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.common.Sessions;
import com.oldbook.common.VisitorId;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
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
	private final Sessions sessions;

	OwnerController(OwnerService owners, AttemptLimiter limiter, VisitorId visitorId, Sessions sessions) {
		this.owners = owners;
		this.limiter = limiter;
		this.visitorId = visitorId;
		this.sessions = sessions;
	}

	@PostMapping("/session")
	SignedIn signIn(@Valid @RequestBody SignIn input, HttpServletRequest request, HttpServletResponse response) {
		limitFailures(request, () -> owners.checkSignIn(input.username(), input.password()));
		sessions.start(OwnerService.SESSION_NAME, "OWNER", request, response);
		return new SignedIn(input.username());
	}

	@GetMapping("/session")
	SignedIn current() {
		return new SignedIn(owners.username());
	}

	@DeleteMapping("/session")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void signOut(HttpSession session) {
		session.invalidate();
	}

	@PutMapping("/password")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void changePassword(@Valid @RequestBody PasswordChange input, HttpServletRequest request) {
		limitFailures(request, () -> owners.checkCurrentPassword(input.currentPassword()));
		owners.changePassword(input.newPassword(), request.getSession().getId());
	}

	private void limitFailures(HttpServletRequest request, Runnable check) {
		limiter.run(Kind.OWNER_SIGN_IN, visitorId.of(request.getRemoteAddr()), () -> {
			check.run();
			return null;
		});
	}
}
