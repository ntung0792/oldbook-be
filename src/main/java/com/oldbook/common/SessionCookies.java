package com.oldbook.common;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.session.web.http.CookieHttpSessionIdResolver;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.session.web.http.HttpSessionIdResolver;
import org.springframework.stereotype.Component;

/**
 * Keeps the sign-in of the owner and of a customer apart, even in the same browser. Each has its own cookie, and the
 * address of the request decides which of the two is read, set or removed.
 */
@Component
@ConditionalOnWebApplication
class SessionCookies implements HttpSessionIdResolver {

	private final RequestMatcher ownerAddress = PathPatternRequestMatcher.withDefaults()
			.matcher(SecurityConfig.OWNER_ADDRESSES);
	private final HttpSessionIdResolver owner;
	private final HttpSessionIdResolver customer;

	SessionCookies(@Value("${secure-cookies}") boolean secure) {
		this.owner = cookie("owner-session", "/api/admin", secure);
		this.customer = cookie("customer-session", "/api", secure);
	}

	private static HttpSessionIdResolver cookie(String name, String path, boolean secure) {
		DefaultCookieSerializer cookie = new DefaultCookieSerializer();
		cookie.setCookieName(name);
		cookie.setCookiePath(path);
		cookie.setUseHttpOnlyCookie(true);
		cookie.setUseSecureCookie(secure);
		cookie.setSameSite("Strict");
		CookieHttpSessionIdResolver resolver = new CookieHttpSessionIdResolver();
		resolver.setCookieSerializer(cookie);
		return resolver;
	}

	private HttpSessionIdResolver cookieFor(HttpServletRequest request) {
		return ownerAddress.matches(request) ? owner : customer;
	}

	@Override
	public List<String> resolveSessionIds(HttpServletRequest request) {
		return cookieFor(request).resolveSessionIds(request);
	}

	@Override
	public void setSessionId(HttpServletRequest request, HttpServletResponse response, String sessionId) {
		cookieFor(request).setSessionId(request, response, sessionId);
	}

	@Override
	public void expireSession(HttpServletRequest request, HttpServletResponse response) {
		cookieFor(request).expireSession(request, response);
	}
}
