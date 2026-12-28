package com.oldbook.customer;

import java.util.Locale;

import com.oldbook.common.PhoneNumber;
import com.oldbook.common.Text;

/**
 * What a customer enters to sign in: a phone number, an email address or a nickname. Exactly one part is not empty. A
 * nickname starts with a letter and has no "@", so it can never be taken for one of the others.
 */
record SignInName(String phone, String email, String nickname) {

	static final String NICKNAME_PATTERN = "[A-Za-z][A-Za-z0-9._-]*";

	static SignInName of(String entered) {
		String phone = PhoneNumber.normalize(entered);
		if (phone.matches(PhoneNumber.PATTERN)) {
			return new SignInName(phone, "", "");
		}
		String name = entered.toLowerCase(Locale.ROOT);
		return name.contains("@") ? new SignInName("", name, "") : new SignInName("", "", name);
	}

	/** Two addresses that differ only in capital letters count as the same. */
	static String cleanEmail(String entered) {
		String email = Text.clean(entered);
		return email == null ? null : email.toLowerCase(Locale.ROOT);
	}
}
