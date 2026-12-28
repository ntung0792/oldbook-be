package com.oldbook.signin;

/** What a signed-in person may do. SecurityConfig decides which addresses each role can reach. */
public enum Role {
	OWNER, CUSTOMER,
	/** A customer with a temporary password, who can only set a new one or sign out. */
	PASSWORD_CHANGE
}
