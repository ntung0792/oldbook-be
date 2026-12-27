package com.oldbook.owner;

import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.common.VisitorId;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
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
	private final HttpSessionSecurityContextRepository contexts = new HttpSessionSecurityContextRepository();

	OwnerController(OwnerService owners, AttemptLimiter limiter, VisitorId visitorId) {
		this.owners = owners;
		this.limiter = limiter;
		this.visitorId = visitorId;
	}

	@PostMapping("/session")
	SignedIn signIn(@Valid @RequestBody SignIn input, HttpServletRequest request, HttpServletResponse response) {
		limitFailures(request, () -> owners.checkSignIn(input.username(), input.password()));

		// Always a new session, so an id that someone knew before signing in is useless.
		HttpSession old = request.getSession(false);
		if (old != null) {
			old.invalidate();
		}
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(input.username(), null,
				AuthorityUtils.NO_AUTHORITIES));
		contexts.saveContext(context, request, response);
		return new SignedIn(input.username());
	}

	@GetMapping("/session")
	SignedIn current(Authentication owner) {
		return new SignedIn(owner.getName());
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
		limiter.run(Kind.SIGN_IN, visitorId.of(request.getRemoteAddr()), () -> {
			check.run();
			return null;
		});
	}
}
