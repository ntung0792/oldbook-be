package com.oldbook.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Component;

/** Starts and ends sessions. Each session belongs to a name, so ending one person's sessions affects nobody else. */
@Component
public class Sessions {

	private final JdbcClient jdbc;
	private final HttpSessionSecurityContextRepository contexts = new HttpSessionSecurityContextRepository();

	Sessions(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Signs a person in. SecurityConfig decides what the role may do. */
	public void start(String name, String role, HttpServletRequest request, HttpServletResponse response) {
		// Always a new session, so an id that someone knew before signing in is useless.
		HttpSession old = request.getSession(false);
		if (old != null) {
			old.invalidate();
		}
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(name, null,
				AuthorityUtils.createAuthorityList("ROLE_" + role)));
		contexts.saveContext(context, request, response);
	}

	public void endAll(String name) {
		jdbc.sql("DELETE FROM spring_session WHERE principal_name = :name").param("name", name).update();
	}

	public void endOthers(String name, String currentSessionId) {
		jdbc.sql("DELETE FROM spring_session WHERE principal_name = :name AND session_id <> :id")
				.param("name", name)
				.param("id", currentSessionId)
				.update();
	}
}
