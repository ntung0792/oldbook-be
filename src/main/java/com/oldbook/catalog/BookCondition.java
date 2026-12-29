package com.oldbook.catalog;

public enum BookCondition {
	LIKE_NEW("Như mới"), GOOD("Tốt"), FAIR("Khá"), WORN("Cũ nhiều");

	private final String label;

	BookCondition(String label) {
		this.label = label;
	}

	/** The name that customers read. */
	public String label() {
		return label;
	}

	/** A book with visible damage must describe it. */
	boolean needsNotes() {
		return this == FAIR || this == WORN;
	}
}
