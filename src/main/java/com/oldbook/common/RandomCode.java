package com.oldbook.common;

import java.security.SecureRandom;

/** Random text that cannot be guessed, without characters that look alike: 0 and O, or 1, I and L. */
public final class RandomCode {

	private static final String CHARACTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

	private static final SecureRandom RANDOM = new SecureRandom();

	private RandomCode() {
	}

	public static String create(int length) {
		StringBuilder code = new StringBuilder();
		RANDOM.ints(length, 0, CHARACTERS.length()).forEach(i -> code.append(CHARACTERS.charAt(i)));
		return code.toString();
	}
}
