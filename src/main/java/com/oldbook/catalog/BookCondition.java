package com.oldbook.catalog;

public enum BookCondition {
	LIKE_NEW, GOOD, FAIR, WORN;

	/** A book with visible damage must describe it. */
	boolean needsNotes() {
		return this == FAIR || this == WORN;
	}
}
