package com.oldbook.common;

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

	public HttpStatus status() {
		return status;
	}

	public ApiError error() {
		return error;
	}
}
