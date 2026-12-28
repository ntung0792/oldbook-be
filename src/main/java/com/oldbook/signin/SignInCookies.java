package com.oldbook.signin;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import com.oldbook.signin.Logins.Started;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.web.util.WebUtils;

/**
 * Carries the tokens in cookies that scripts cannot read. The owner and customers have their own cookies, so both can
 * be signed in with the same browser. The address of a request decides which ones count.
 */
@Component
class SignInCookies {

	/** @param refreshPath only the addresses that need the refresh token receive it */
	private record Names(String access, String accessPath, String refresh, String refreshPath) {
	}

	private static final Names OWNER = new Names("owner-access", "/api/admin", "owner-refresh", "/api/admin/session");
	private static final Names CUSTOMER = new Names("customer-access", "/api", "customer-refresh",
			"/api/customer/session");

	private final boolean secure;

	SignInCookies(@Value("${secure-cookies}") boolean secure) {
		this.secure = secure;
	}

	private static Names names(boolean owner) {
		return owner ? OWNER : CUSTOMER;
	}

	Optional<String> accessToken(boolean owner, HttpServletRequest request) {
		return value(request, names(owner).access());
	}

	Optional<String> refreshToken(boolean owner, HttpServletRequest request) {
		return value(request, names(owner).refresh());
	}

	private static Optional<String> value(HttpServletRequest request, String name) {
		return Optional.ofNullable(WebUtils.getCookie(request, name)).map(Cookie::getValue)
				.filter(value -> !value.isBlank());
	}

	void set(HttpServletResponse response, Started started, String accessToken, Instant accessExpiresAt) {
		Names names = names(started.login().person().isOwner());
		add(response, names.access(), names.accessPath(), accessToken, accessExpiresAt);
		if (started.refreshToken() != null) {
			add(response, names.refresh(), names.refreshPath(), started.refreshToken(), started.expiresAt());
		}
	}

	void clear(boolean owner, HttpServletResponse response) {
		Names names = names(owner);
		add(response, names.access(), names.accessPath(), "", Instant.EPOCH);
		add(response, names.refresh(), names.refreshPath(), "", Instant.EPOCH);
	}

	private void add(HttpServletResponse response, String name, String path, String value, Instant expiresAt) {
		Duration left = Duration.between(Instant.now(), expiresAt);
		response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(name, value)
				.path(path)
				.httpOnly(true)
				.secure(secure)
				.sameSite("Strict")
				.maxAge(left.isNegative() ? Duration.ZERO : left)
				.build()
				.toString());
	}
}
