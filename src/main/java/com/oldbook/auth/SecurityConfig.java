package com.oldbook.auth;

import java.io.IOException;
import java.time.Clock;
import java.util.List;

import com.oldbook.common.AddressFingerprint;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/** One administrator from server settings. Everything under /api/admin needs a signed-in session. */
@Configuration
class SecurityConfig {

	private static final String LOGIN = "/api/auth/login";

	private final JsonMapper json;

	SecurityConfig(JsonMapper json) {
		this.json = json;
	}

	@Bean
	SecurityFilterChain security(HttpSecurity http, LoginThrottle throttle, AddressFingerprint fingerprint)
			throws Exception {
		return http
				.authorizeHttpRequests(requests -> requests
						.requestMatchers("/api/admin/**", "/api/auth/me").authenticated()
						.anyRequest().permitAll())
				// The browser sends the XSRF-TOKEN cookie back in a header. Chat has no signed-in state to protect.
				.csrf(csrf -> csrf.spa().ignoringRequestMatchers("/api/chat"))
				.formLogin(login -> login.loginProcessingUrl(LOGIN).permitAll()
						.successHandler((request, response, authentication) -> {
							throttle.succeeded(fingerprint.of(request.getRemoteAddr()));
							response.setStatus(HttpStatus.NO_CONTENT.value());
						})
						.failureHandler((request, response, ex) -> problem(response, HttpStatus.UNAUTHORIZED,
								"Tên đăng nhập hoặc mật khẩu không đúng.")))
				.logout(logout -> logout.logoutUrl("/api/auth/logout")
						.logoutSuccessHandler((request, response, authentication) ->
								response.setStatus(HttpStatus.NO_CONTENT.value())))
				.exceptionHandling(errors -> errors
						.authenticationEntryPoint((request, response, ex) -> problem(response, HttpStatus.UNAUTHORIZED,
								"Vui lòng đăng nhập."))
						.accessDeniedHandler((request, response, ex) -> problem(response, HttpStatus.FORBIDDEN,
								"Phiên làm việc đã hết hạn. Vui lòng tải lại trang.")))
				.requestCache(cache -> cache.disable())
				.addFilterBefore(throttleFilter(throttle, fingerprint), UsernamePasswordAuthenticationFilter.class)
				.build();
	}

	@Bean
	UserDetailsService administrator(@Value("${admin.username}") String username,
			@Value("${admin.password-hash}") String passwordHash) {
		if (!passwordHash.matches("\\$2[aby]\\$\\d\\d\\$.{53}")) {
			throw new IllegalStateException("ADMIN_PASSWORD_HASH is not a bcrypt hash. See deploy/.env.example.");
		}
		return new InMemoryUserDetailsManager(User.withUsername(username).password(passwordHash).roles("ADMIN").build());
	}

	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	@Bean
	Clock clock() {
		return Clock.systemUTC();
	}

	private OncePerRequestFilter throttleFilter(LoginThrottle throttle, AddressFingerprint fingerprint) {
		var loginRequest = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, LOGIN);
		return new OncePerRequestFilter() {
			@Override
			protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
					throws ServletException, IOException {
				long wait = loginRequest.matches(request) ? throttle.tryAttempt(fingerprint.of(request.getRemoteAddr())) : 0;
				if (wait > 0) {
					response.setHeader("Retry-After", Long.toString(wait));
					problem(response, HttpStatus.TOO_MANY_REQUESTS, "Bạn thử quá nhiều lần. Vui lòng đợi " + wait + " giây.");
					return;
				}
				chain.doFilter(request, response);
			}
		};
	}

	private void problem(HttpServletResponse response, HttpStatus status, String message) throws IOException {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, message);
		problem.setProperty("errors", List.of());
		response.setStatus(status.value());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		response.setCharacterEncoding("UTF-8");
		response.getWriter().write(json.writeValueAsString(problem));
	}
}
