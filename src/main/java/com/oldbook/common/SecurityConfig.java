package com.oldbook.common;

import java.io.IOException;

import jakarta.servlet.http.HttpServletResponse;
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
import org.springframework.security.web.csrf.CsrfException;
import tools.jackson.databind.json.JsonMapper;

@Configuration
@ConditionalOnWebApplication
class SecurityConfig {

	static final String OWNER_ADDRESSES = "/api/admin/**";

	private final JsonMapper json;

	SecurityConfig(JsonMapper json) {
		this.json = json;
	}

	@Bean
	SecurityFilterChain security(HttpSecurity http) throws Exception {
		return http
				.authorizeHttpRequests(requests -> requests
						.requestMatchers(HttpMethod.POST, "/api/admin/session").permitAll()
						.requestMatchers(OWNER_ADDRESSES).hasRole("OWNER")
						.requestMatchers(HttpMethod.POST, "/api/customer/account").permitAll()
						.requestMatchers("/api/customer/session").permitAll()
						.requestMatchers(HttpMethod.PUT, "/api/customer/password").hasAnyRole("CUSTOMER", "PASSWORD_CHANGE")
						.requestMatchers("/api/customer/**").hasRole("CUSTOMER")
						.anyRequest().permitAll())
				// Every change must repeat the XSRF-TOKEN cookie in a header, which other sites cannot do.
				.csrf(CsrfConfigurer::spa)
				.exceptionHandling(errors -> errors
						.authenticationEntryPoint((request, response, e) ->
								write(response, HttpStatus.UNAUTHORIZED, "SIGN_IN_REQUIRED"))
						.accessDeniedHandler((request, response, e) -> {
							if (e instanceof CsrfException) {
								write(response, HttpStatus.FORBIDDEN, "FORBIDDEN");
							}
							else {
								// Someone without the right role gets the same answer as someone who is not signed in.
								write(response, HttpStatus.UNAUTHORIZED, "SIGN_IN_REQUIRED");
							}
						}))
				// Sessions starts every session, and nothing else may create one.
				.requestCache(AbstractHttpConfigurer::disable)
				.logout(AbstractHttpConfigurer::disable)
				.build();
	}

	private void write(HttpServletResponse response, HttpStatus status, String code) throws IOException {
		response.setStatus(status.value());
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.getWriter().write(json.writeValueAsString(ApiError.of(code)));
	}
}
