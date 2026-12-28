package com.oldbook.signin;

import java.time.Instant;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import com.oldbook.signin.Logins.Started;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;

/** Signs people in and out of the current browser. The password or other proof is checked before. */
@Component
public class SignIns {

	private final Logins logins;
	private final AccessTokens accessTokens;
	private final SignInCookies cookies;

	SignIns(Logins logins, AccessTokens accessTokens, SignInCookies cookies) {
		this.logins = logins;
		this.accessTokens = accessTokens;
		this.cookies = cookies;
	}

	/** @param currentRole refuses when the password has changed since it was checked */
	public Role start(Person person, Supplier<Role> currentRole, HttpServletResponse response) {
		Started started = logins.start(person, currentRole);
		answer(started, response);
		return started.login().role();
	}

	/**
	 * Gives the browser a new access token, and removes its cookies when the login has ended.
	 *
	 * @param currentRole asks what the person may do now. Empty ends the login.
	 */
	public void refresh(boolean owner, HttpServletRequest request, HttpServletResponse response,
			Function<Person, Optional<Role>> currentRole) {
		Optional<Started> started = cookies.refreshToken(owner, request)
				.flatMap(token -> logins.refresh(owner, token, currentRole));
		if (started.isEmpty()) {
			cookies.clear(owner, response);
			throw CurrentLogin.signInRequired();
		}
		answer(started.get(), response);
	}

	/** True when the access token is missing, but the browser can still ask for a new one. */
	public boolean canRefresh(boolean owner, HttpServletRequest request) {
		return cookies.refreshToken(owner, request).isPresent();
	}

	/** Works without a valid access token too. */
	public void end(boolean owner, CurrentLogin login, HttpServletRequest request, HttpServletResponse response) {
		if (login != null) {
			logins.end(login.id());
		}
		cookies.refreshToken(owner, request).ifPresent(token -> logins.endByToken(owner, token));
		cookies.clear(owner, response);
	}

	public void endEverywhere(Person person, HttpServletResponse response) {
		logins.endAll(person);
		cookies.clear(person.isOwner(), response);
	}

	private void answer(Started started, HttpServletResponse response) {
		Instant soon = Instant.now().plus(AccessTokens.LIFETIME);
		Instant expiresAt = soon.isBefore(started.expiresAt()) ? soon : started.expiresAt();
		cookies.set(response, started, accessTokens.create(started.login(), expiresAt), expiresAt);
	}
}
