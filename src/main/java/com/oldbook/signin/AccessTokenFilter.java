package com.oldbook.signin;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Finds out who sends a request. Without a valid access token the visitor is a guest, so an old cookie never keeps
 * anyone from looking at books.
 *
 * <p>The "resource server" of Spring Security is not used, because it switches off the protection against other sites
 * for requests with a token. That is only safe when the token is not in a cookie.
 */
class AccessTokenFilter extends OncePerRequestFilter {

	private final RequestMatcher ownerAddress = PathPatternRequestMatcher.withDefaults()
			.matcher(SecurityConfig.OWNER_ADDRESSES);
	private final SignInCookies cookies;
	private final AccessTokens accessTokens;
	private final EndedLogins endedLogins;

	AccessTokenFilter(SignInCookies cookies, AccessTokens accessTokens, EndedLogins endedLogins) {
		this.cookies = cookies;
		this.accessTokens = accessTokens;
		this.endedLogins = endedLogins;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		boolean owner = ownerAddress.matches(request);
		cookies.accessToken(owner, request)
				.flatMap(accessTokens::read)
				// The owner's token in the customer's cookie is no sign-in, and the other way round.
				.filter(login -> login.person().isOwner() == owner)
				.filter(login -> !endedLogins.contains(login.id()))
				.ifPresent(AccessTokenFilter::signIn);
		chain.doFilter(request, response);
	}

	private static void signIn(CurrentLogin login) {
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(login, null,
				AuthorityUtils.createAuthorityList("ROLE_" + login.role())));
		SecurityContextHolder.setContext(context);
	}
}
