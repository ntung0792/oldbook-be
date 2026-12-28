package com.oldbook.common;

public final class EmailAddress {

	/** One ordinary address. Spaces, line breaks and commas are refused, so nobody can add another recipient. */
	public static final String PATTERN = "[A-Za-z0-9_%+'-]+(\\.[A-Za-z0-9_%+'-]+)*@([A-Za-z0-9-]+\\.)+[A-Za-z]{2,}";

	public static final int MAX_LENGTH = 254;

	private EmailAddress() {
	}
}
