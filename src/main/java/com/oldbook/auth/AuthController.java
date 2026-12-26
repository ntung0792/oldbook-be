package com.oldbook.auth;

import java.security.Principal;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AuthController {

	record Me(String username) {
	}

	/** Tells the web app who is signed in. Sign-in and sign-out are handled in SecurityConfig. */
	@GetMapping("/api/auth/me")
	Me me(Principal principal) {
		return new Me(principal.getName());
	}
}
