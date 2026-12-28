package com.oldbook.signin;

/** The owner or one customer. Tokens carry the name. */
public record Person(Long customerId) {

	public static final Person OWNER = new Person(null);

	private static final String OWNER_NAME = "owner";
	private static final String CUSTOMER_PREFIX = "customer:";

	public static Person customer(long id) {
		return new Person(id);
	}

	static Person named(String name) {
		if (OWNER_NAME.equals(name)) {
			return OWNER;
		}
		if (name == null || !name.startsWith(CUSTOMER_PREFIX)) {
			throw new IllegalArgumentException("Unknown person");
		}
		return customer(Long.parseLong(name.substring(CUSTOMER_PREFIX.length())));
	}

	boolean isOwner() {
		return customerId == null;
	}

	String name() {
		return isOwner() ? OWNER_NAME : CUSTOMER_PREFIX + customerId;
	}
}
