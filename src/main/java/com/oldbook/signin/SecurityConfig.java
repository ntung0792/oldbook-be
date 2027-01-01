package com.oldbook.signin;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.security.MessageDigest;

import com.oldbook.common.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.CsrfConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfException;
import tools.jackson.databind.json.JsonMapper;

@Configuration
@ConditionalOnWebApplication
class SecurityConfig {

	static final String OWNER_ADDRESSES = "/api/admin/**";

	private final JsonMapper json;
	private final String metricsKey;

	SecurityConfig(JsonMapper json, MetricsProperties metrics) {
		this.json = json;
		this.metricsKey = metrics.key();
	}

	@Bean
	SecurityFilterChain security(HttpSecurity http, SignInCookies cookies, AccessTokens accessTokens,
			EndedLogins endedLogins) throws Exception {
		return http
				.authorizeHttpRequests(requests -> requests
						.requestMatchers(HttpMethod.POST, "/api/admin/session", "/api/admin/session/refresh").permitAll()
						.requestMatchers("/api/prometheus").access((login, context) ->
								new AuthorizationDecision(hasMetricsKey(context.getRequest())))
						.requestMatchers(OWNER_ADDRESSES).hasRole("OWNER")
						.requestMatchers(HttpMethod.POST, "/api/customer/account").permitAll()
						.requestMatchers("/api/customer/password-reset").permitAll()
						.requestMatchers("/api/customer/session", "/api/customer/session/refresh").permitAll()
						.requestMatchers(HttpMethod.GET, "/api/customer/google").permitAll()
						.requestMatchers(HttpMethod.POST, "/api/customer/google/session").permitAll()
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
				.addFilterBefore(new AccessTokenFilter(cookies, accessTokens, endedLogins),
						UsernamePasswordAuthenticationFilter.class)
				// Everything about a visitor is in the cookies. The server keeps no session. The policy STATELESS is not
				// used, because it takes every request for a new sign-in and then replaces the XSRF-TOKEN cookie.
				.sessionManagement(AbstractHttpConfigurer::disable)
				.securityContext(context -> context
						.securityContextRepository(new RequestAttributeSecurityContextRepository()))
				.requestCache(AbstractHttpConfigurer::disable)
				.logout(AbstractHttpConfigurer::disable)
				.build();
	}

	private boolean hasMetricsKey(HttpServletRequest request) {
		String sent = request.getHeader(HttpHeaders.AUTHORIZATION);
		if (metricsKey.isEmpty() || sent == null) {
			return false;
		}
		// Takes equally long for every wrong key, so nobody can guess it letter by letter.
		return MessageDigest.isEqual(sent.getBytes(UTF_8), ("Bearer " + metricsKey).getBytes(UTF_8));
	}

	private void write(HttpServletResponse response, HttpStatus status, String code) throws IOException {
		response.setStatus(status.value());
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.getWriter().write(json.writeValueAsString(ApiError.of(code)));
	}
}
