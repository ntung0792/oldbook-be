package com.oldbook.common;

import java.nio.charset.StandardCharsets;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Stores and checks passwords of the owner and of customers. Only hashes are kept. */
@Component
public class Passwords {

	private final PasswordEncoder encoder = new BCryptPasswordEncoder(12);
	private final String anyHash = encoder.encode("nobody");

	public static boolean hasLength(String password, int minimum) {
		// BCrypt reads at most 72 bytes. Vietnamese letters can take up to 3 bytes each.
		return password.length() >= minimum && password.getBytes(StandardCharsets.UTF_8).length <= 72;
	}

	public String hash(String password) {
		return encoder.encode(password);
	}

	/** Without a hash, because the account does not exist, this takes the same time and is always false. */
	public boolean matches(String password, String hash) {
		boolean matches = encoder.matches(password, hash == null ? anyHash : hash);
		return matches && hash != null;
	}
}
