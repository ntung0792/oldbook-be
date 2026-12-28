package com.oldbook.signin;

import java.security.Principal;

import com.oldbook.common.ApiException;
import org.springframework.http.HttpStatus;

/**
 * Who sends the current request, as proven by the access token. Controllers get it with AuthenticationPrincipal, and
 * null for a guest.
 *
 * @param id the login in the database. One person can have several, for example on a phone and a computer.
 */
public record CurrentLogin(long id, Person person, Role role) implements Principal {

	public CurrentLogin {
		if (person.isOwner() != (role == Role.OWNER)) {
			throw new IllegalArgumentException("The role does not fit the person");
		}
	}

	/** The signed-in customer, for everything that a guest cannot do. Refuses a temporary password too. */
	public static long customerId(CurrentLogin login) {
		if (login == null || login.role() != Role.CUSTOMER) {
			throw signInRequired();
		}
		return login.person().customerId();
	}

	public static ApiException signInRequired() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "SIGN_IN_REQUIRED");
	}

	@Override
	public String getName() {
		return person.name();
	}
}
