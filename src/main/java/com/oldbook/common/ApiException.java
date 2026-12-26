package com.oldbook.common;

import java.util.List;

import org.springframework.http.HttpStatus;

/** A refusal whose Vietnamese message is safe to show to the user. */
public class ApiException extends RuntimeException {

	private final HttpStatus status;
	private final List<FieldMessage> errors;

	public ApiException(HttpStatus status, String message, List<FieldMessage> errors) {
		super(message);
		this.status = status;
		this.errors = List.copyOf(errors);
	}

	public ApiException(HttpStatus status, String message) {
		this(status, message, List.of());
	}

	public static ApiException notFound(String message) {
		return new ApiException(HttpStatus.NOT_FOUND, message);
	}

	public static ApiException invalid(List<FieldMessage> errors) {
		return new ApiException(HttpStatus.BAD_REQUEST, "Vui lòng kiểm tra lại thông tin.", errors);
	}

	public HttpStatus status() {
		return status;
	}

	public List<FieldMessage> errors() {
		return errors;
	}
}
