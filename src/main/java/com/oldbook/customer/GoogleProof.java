package com.oldbook.customer;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;

import com.oldbook.common.ApiException;
import com.oldbook.common.AttemptLimiter;
import com.oldbook.common.AttemptLimiter.Kind;
import com.oldbook.common.Text;
import com.oldbook.common.VisitorId;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.WebUtils;

/**
 * Checks the ID token that Google's button gives to the website. The token must be made by Google, for this store,
 * a moment ago, and for this browser: Google repeats a value in it that belongs to a cookie of the browser.
 */
@Component
class GoogleProof {

	/** @param email missing when Google has not checked it */
	record GoogleUser(String subject, String email, String name) {
	}

	private static final Logger log = LoggerFactory.getLogger(GoogleProof.class);

	private static final Set<String> ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");
	private static final Duration MAX_AGE = Duration.ofMinutes(10);
	/** How much Google's clock and ours may differ. */
	private static final Duration CLOCK_SKEW = Duration.ofMinutes(1);
	private static final String COOKIE = "google-nonce";

	private final SecureRandom random = new SecureRandom();
	private final GoogleProperties properties;
	private final AttemptLimiter limiter;
	private final VisitorId visitorId;
	private final boolean secureCookies;
	private final NimbusJwtDecoder decoder;

	GoogleProof(GoogleProperties properties, AttemptLimiter limiter, VisitorId visitorId,
			@Value("${secure-cookies}") boolean secureCookies) {
		this.properties = properties;
		this.limiter = limiter;
		this.visitorId = visitorId;
		this.secureCookies = secureCookies;
		this.decoder = decoder(properties);
	}

	private static NimbusJwtDecoder decoder(GoogleProperties properties) {
		SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
		requests.setConnectTimeout(Duration.ofSeconds(5));
		requests.setReadTimeout(Duration.ofSeconds(5));
		// Fetches Google's keys when the first token arrives, and keeps them for a few minutes.
		NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(properties.keysUrl())
				.jwsAlgorithm(SignatureAlgorithm.RS256)
				.restOperations(new RestTemplate(requests))
				.build();
		JwtTimestampValidator time = new JwtTimestampValidator(CLOCK_SKEW);
		time.setAllowEmptyExpiryClaim(false);
		decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(time, token -> check(token, properties)));
		return decoder;
	}

	private static OAuth2TokenValidatorResult check(Jwt token, GoogleProperties properties) {
		Instant now = Instant.now();
		Instant issuedAt = token.getIssuedAt();
		String issuer = token.getClaimAsString("iss");
		boolean valid = issuer != null && ISSUERS.contains(issuer)
				&& List.of(properties.clientId()).equals(token.getAudience())
				&& token.getSubject() != null && !token.getSubject().isBlank()
				// Spring invents a time close to the expiry when the token has none. That is refused as well.
				&& issuedAt != null && issuedAt.isAfter(now.minus(MAX_AGE)) && issuedAt.isBefore(now.plus(CLOCK_SKEW));
		return valid ? OAuth2TokenValidatorResult.success()
				: OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
	}

	/** The value that Google must repeat. The browser keeps its secret half in a cookie that scripts cannot read. */
	String nonce(HttpServletRequest request, HttpServletResponse response) {
		// Kept when there is one already, so a second tab does not disturb the first.
		String secret = secret(request);
		if (secret == null) {
			byte[] bytes = new byte[32];
			random.nextBytes(bytes);
			secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
			setCookie(response, secret, Duration.ofSeconds(-1));
		}
		return hash(secret);
	}

	/** Fails when the token does not prove who the visitor is. Shares its count with failed sign-ins. */
	GoogleUser check(String credential, HttpServletRequest request) {
		requireEnabled();
		try {
			Jwt token = limiter.run(Kind.CUSTOMER_SIGN_IN, visitorId.of(request.getRemoteAddr()),
					() -> decode(credential, secret(request)));
			return new GoogleUser(token.getSubject(),
					Boolean.TRUE.equals(token.getClaim("email_verified")) ? Text.clean(token.getClaimAsString("email"))
							: null,
					Text.clean(token.getClaimAsString("name")));
		}
		catch (JwtException e) {
			// Not the visitor's fault, so it is not counted.
			log.warn("Google's keys cannot be read: {}", e.getClass().getSimpleName());
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "GOOGLE_UNAVAILABLE");
		}
	}

	private Jwt decode(String credential, String secret) {
		try {
			Jwt token = decoder.decode(credential);
			String nonce = token.getClaimAsString("nonce");
			if (secret == null || nonce == null || !same(nonce, hash(secret))) {
				throw failed();
			}
			return token;
		}
		catch (BadJwtException e) {
			throw failed();
		}
	}

	static ApiException failed() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "GOOGLE_SIGN_IN_FAILED");
	}

	/** Call this after the token did its work, so nobody can use it again. */
	void finish(HttpServletResponse response) {
		setCookie(response, "", Duration.ZERO);
	}

	void requireEnabled() {
		if (!properties.enabled()) {
			throw ApiException.notFound();
		}
	}

	private static String secret(HttpServletRequest request) {
		Cookie cookie = WebUtils.getCookie(request, COOKIE);
		return cookie == null || cookie.getValue().isBlank() ? null : cookie.getValue();
	}

	private void setCookie(HttpServletResponse response, String value, Duration maxAge) {
		response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE, value)
				.path("/api/customer")
				.httpOnly(true)
				.secure(secureCookies)
				.sameSite("Strict")
				.maxAge(maxAge)
				.build()
				.toString());
	}

	private static boolean same(String one, String other) {
		return MessageDigest.isEqual(one.getBytes(StandardCharsets.UTF_8), other.getBytes(StandardCharsets.UTF_8));
	}

	private static String hash(String secret) {
		try {
			return Base64.getUrlEncoder().withoutPadding().encodeToString(
					MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}
}
