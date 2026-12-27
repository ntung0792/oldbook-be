package com.oldbook.owner;

import java.io.Console;

import org.springframework.core.env.Environment;

/**
 * The sign-in details given to a command. The username is --username=... The password is asked for, or read from
 * the OWNER_PASSWORD environment variable. It is never an argument, because other programs can see those.
 */
public record OwnerAccount(String username, String password) {

	public static OwnerAccount read(Environment environment) {
		String username = environment.getProperty("username", "").strip();
		if (username.isEmpty() || username.length() > 100) {
			throw new IllegalArgumentException("Add --username=... with 1 to 100 characters");
		}
		String password = readPassword();
		if (!OwnerService.isAllowed(password)) {
			throw new IllegalArgumentException("The password needs at least 12 characters and at most 72 bytes");
		}
		return new OwnerAccount(username, password);
	}

	private static String readPassword() {
		String password = System.getenv("OWNER_PASSWORD");
		if (password != null) {
			return password;
		}
		Console console = System.console();
		// Also null when the input ends, for example with Ctrl-D.
		char[] typed = console == null ? null : console.readPassword("New password: ");
		if (typed == null) {
			throw new IllegalArgumentException("Set OWNER_PASSWORD, or run this in a terminal and type the password");
		}
		return new String(typed);
	}
}
