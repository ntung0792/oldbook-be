package com.oldbook;

import java.util.stream.Stream;

import jakarta.servlet.http.Cookie;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Sends the cookie and header that the website sends with every change. The csrf() of Spring Security is not used,
 * because it also changes the shared server, which then refuses the tests that use a real connection.
 */
public final class Csrf {

	private Csrf() {
	}

	public static RequestPostProcessor csrf() {
		return request -> {
			Cookie[] cookies = request.getCookies() == null ? new Cookie[0] : request.getCookies();
			request.setCookies(Stream.concat(Stream.of(cookies), Stream.of(new Cookie("XSRF-TOKEN", "token")))
					.toArray(Cookie[]::new));
			request.addHeader("X-XSRF-TOKEN", "token");
			return request;
		};
	}
}
