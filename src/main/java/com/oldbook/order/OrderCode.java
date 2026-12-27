package com.oldbook.order;

import java.security.SecureRandom;

import com.oldbook.store.StoreMode;

/** Creates order codes that cannot be guessed, without characters that look alike: 0 and O, or 1, I and L. */
final class OrderCode {

	static final String CHARACTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

	private static final SecureRandom RANDOM = new SecureRandom();

	private OrderCode() {
	}

	static String create(StoreMode mode) {
		StringBuilder code = new StringBuilder(mode == StoreMode.DEMO ? "DEMO-" : "");
		RANDOM.ints(8, 0, CHARACTERS.length()).forEach(i -> code.append(CHARACTERS.charAt(i)));
		return code.toString();
	}
}
