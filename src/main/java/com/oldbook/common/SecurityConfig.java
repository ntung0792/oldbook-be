package com.oldbook.common;

import java.io.IOException;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.CsrfConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;
import tools.jackson.databind.json.JsonMapper;

@Configuration
@ConditionalOnWebApplication
class SecurityConfig {

	private final JsonMapper json;

	SecurityConfig(JsonMapper json) {
		this.json = json;
	}

	@Bean
	SecurityFilterChain security(HttpSecurity http) throws Exception {
		return http
				.authorizeHttpRequests(requests -> requests
						.requestMatchers(HttpMethod.POST, "/api/admin/session").permitAll()
						.requestMatchers("/api/admin/**").authenticated()
						.anyRequest().permitAll())
				// Every change must repeat the XSRF-TOKEN cookie in a header, which other sites cannot do.
				.csrf(CsrfConfigurer::spa)
				.exceptionHandling(errors -> errors
						.authenticationEntryPoint((request, response, e) ->
								write(response, HttpStatus.UNAUTHORIZED, "SIGN_IN_REQUIRED"))
						.accessDeniedHandler((request, response, e) ->
								write(response, HttpStatus.FORBIDDEN, "FORBIDDEN")))
				// Signing in and out is done by OwnerController, and nothing else may create a session.
				.requestCache(AbstractHttpConfigurer::disable)
				.logout(AbstractHttpConfigurer::disable)
				.build();
	}

	@Bean
	CookieSerializer sessionCookie(@Value("${secure-cookies}") boolean secure) {
		DefaultCookieSerializer cookie = new DefaultCookieSerializer();
		cookie.setCookieName("session");
		cookie.setCookiePath("/api");
		cookie.setUseHttpOnlyCookie(true);
		cookie.setUseSecureCookie(secure);
		cookie.setSameSite("Strict");
		return cookie;
	}

	private void write(HttpServletResponse response, HttpStatus status, String code) throws IOException {
		response.setStatus(status.value());
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.getWriter().write(json.writeValueAsString(ApiError.of(code)));
	}
}
