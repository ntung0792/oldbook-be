package com.oldbook.common;

import java.util.List;

/** The body of every error response. The website turns the codes into Vietnamese messages. */
public record ApiError(String code, List<Field> fields) {

	public record Field(String field, String code) {
	}

	public static ApiError of(String code) {
		return new ApiError(code, List.of());
	}
}
