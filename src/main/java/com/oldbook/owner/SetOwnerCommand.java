package com.oldbook.owner;

import java.io.Console;

import com.oldbook.common.ApiException;
import com.oldbook.common.Command;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Creates the owner account or resets a forgotten password: --command=set-owner --username=...
 * The password is asked for, or read from the OWNER_PASSWORD environment variable. It is never an
 * argument, because other programs can see those.
 */
@Component
@ConditionalOnProperty(name = "command", havingValue = "set-owner")
class SetOwnerCommand implements Command {

	private final OwnerService owners;
	private final Environment environment;

	SetOwnerCommand(OwnerService owners, Environment environment) {
		this.owners = owners;
		this.environment = environment;
	}

	@Override
	public void run(ApplicationArguments arguments) {
		String username = environment.getProperty("username", "").strip();
		if (username.isEmpty() || username.length() > 100) {
			throw new IllegalArgumentException("Add --username=... with 1 to 100 characters");
		}
		try {
			owners.setOwner(username, readPassword());
		}
		catch (ApiException e) {
			throw new IllegalArgumentException("The password needs at least 12 characters and at most 72 bytes");
		}
		System.out.println("The owner account is ready. All sessions were signed out.");
	}

	private String readPassword() {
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
