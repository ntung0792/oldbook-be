package com.oldbook.customer;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;

import com.oldbook.common.ApiException;
import com.oldbook.common.Passwords;
import com.oldbook.common.PhoneNumber;

/** What a customer may choose as a password. */
final class PasswordRules {

	/** Very common passwords of at least 8 characters, in lower case. */
	private static final Set<String> COMMON = Set.of(
			"12345678", "123456789", "1234567890", "0123456789", "12345678910", "87654321", "987654321", "0987654321",
			"123123123", "12341234", "11223344", "1122334455", "112233445566", "123456123", "123456654321", "147258369",
			"password", "password1", "password12", "password123", "passw0rd", "p@ssw0rd", "p@ssword",
			"qwertyui", "qwertyuiop", "qwerty12", "qwerty123", "qwerty123456", "1q2w3e4r", "1q2w3e4r5t", "1qaz2wsx",
			"asdfghjk", "asdfghjkl", "zxcvbnm123", "abcdefgh", "abcd1234", "abc12345", "abc123456", "abc123456789",
			"a1234567", "a12345678", "a123456789", "aa123456", "aa12345678", "123456aa", "123456abc", "12345678a",
			"iloveyou", "iloveyou1", "sunshine", "princess", "football", "baseball", "superman", "welcome1",
			"admin123", "administrator", "letmein1", "changeme", "matkhau1", "matkhau123", "matkhau123456",
			"anhyeuem", "emyeuanh", "anhyeuem123", "emyeuanh123", "anhnhoem", "iloveyou123", "khongbiet", "khongcopass",
			"vietnam1", "vietnam123", "saigon123", "hanoi123");

	private PasswordRules() {
	}

	/** @param names what opens the account. Some can be missing. */
	static void check(String field, String password, String... names) {
		if (!Passwords.hasLength(password, 8)) {
			throw ApiException.invalid(field, "LENGTH");
		}
		boolean oneCharacter = password.chars().distinct().count() == 1;
		if (oneCharacter || COMMON.contains(password.toLowerCase(Locale.ROOT))
				|| Arrays.stream(names).anyMatch(name -> password.equalsIgnoreCase(name)
						|| PhoneNumber.normalize(password).equals(name))) {
			throw ApiException.invalid(field, "TOO_COMMON");
		}
	}
}
