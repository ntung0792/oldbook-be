package com.oldbook.common;

import java.util.List;

import org.springframework.http.HttpStatus;

/** Thrown when a business rule refuses a request. */
public class ApiException extends RuntimeException {

	private final HttpStatus status;
	private final ApiError error;

	public ApiException(HttpStatus status, String code) {
		this(status, ApiError.of(code));
	}

	public ApiException(HttpStatus status, ApiError error) {
		super(error.code());
		this.status = status;
		this.error = error;
	}

	/** One field has a value that cannot be accepted. */
	public static ApiException invalid(String field, String code) {
		return new ApiException(HttpStatus.BAD_REQUEST,
				new ApiError("INVALID_INPUT", List.of(new ApiError.Field(field, code))));
	}

	public static ApiException notFound() {
		return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND");
	}

	public HttpStatus status() {
		return status;
	}

	public ApiError error() {
		return error;
	}
}
