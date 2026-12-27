package com.oldbook.order;

import java.time.Duration;
import java.util.UUID;

import com.oldbook.common.VisitorId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/** Identifies the browser that placed an order. Only that browser can open the confirmation page. */
@Component
class BrowserCookie {

	static final String NAME = "browser";

	private final VisitorId secret;
	private final boolean secure;

	BrowserCookie(VisitorId secret, @Value("${secure-cookies}") boolean secure) {
		this.secret = secret;
		this.secure = secure;
	}

	/**
	 * The value for a browser that has none yet. It comes from the idempotency key, so when a customer presses
	 * the button twice, both answers set the same cookie. The key itself is known only to that browser.
	 */
	String valueFor(UUID idempotencyKey) {
		return secret.hash("browser cookie", idempotencyKey.toString());
	}

	/** What the database stores. It cannot be turned back into the cookie. */
	String hash(String value) {
		return secret.hash("stored browser cookie", value);
	}

	ResponseCookie create(String value) {
		return ResponseCookie.from(NAME, value)
				.path("/api/orders")
				.httpOnly(true)
				.secure(secure)
				.sameSite("Strict")
				.maxAge(Duration.ofDays(30))
				.build();
	}
}
