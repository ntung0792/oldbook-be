package com.oldbook.common;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The body of every error response. The website turns the codes into Vietnamese messages.
 *
 * @param details current values that explain a conflict, such as a changed quantity. Left out of other errors.
 */
public record ApiError(String code, List<Field> fields,
		@JsonInclude(JsonInclude.Include.NON_NULL) Map<String, Object> details) {

	public record Field(String field, String code) {
	}

	public ApiError(String code, List<Field> fields) {
		this(code, fields, null);
	}

	public static ApiError of(String code) {
		return new ApiError(code, List.of());
	}
}
