package com.oldbook.common;

import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Gives every error the same format, without technical details. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

	@ExceptionHandler
	ResponseEntity<ApiError> handleApiException(ApiException e) {
		return ResponseEntity.status(e.status()).body(e.error());
	}

	@ExceptionHandler
	ResponseEntity<ApiError> handleUnexpected(Exception e) {
		// Messages are left out because they can contain personal data, such as a phone number.
		log.error("Unexpected error: {}", describe(e));
		return ResponseEntity.internalServerError().body(ApiError.of("INTERNAL_ERROR"));
	}

	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException e,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<ApiError.Field> fields = e.getFieldErrors().stream()
				.map(error -> new ApiError.Field(error.getField(), fieldCode(error.getCode())))
				.toList();
		return ResponseEntity.badRequest().body(new ApiError("INVALID_INPUT", fields));
	}

	@Override
	protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException e,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<ApiError.Field> fields = e.getParameterValidationResults().stream()
				.flatMap(result -> result.getResolvableErrors().stream().map(error -> {
					String name = error instanceof FieldError fieldError ? fieldError.getField()
							: result.getMethodParameter().getParameterName();
					String[] codes = Objects.requireNonNullElse(error.getCodes(), new String[] { "" });
					return new ApiError.Field(name, fieldCode(codes[codes.length - 1]));
				}))
				.toList();
		return ResponseEntity.badRequest().body(new ApiError("INVALID_INPUT", fields));
	}

	@Override
	protected ResponseEntity<Object> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException e,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		return ResponseEntity.status(status).body(ApiError.of("PHOTO_TOO_LARGE"));
	}

	@Override
	protected ResponseEntity<Object> handleExceptionInternal(Exception e, Object body, HttpHeaders headers,
			HttpStatusCode status, WebRequest request) {
		HttpStatus known = HttpStatus.resolve(status.value());
		String code = known == null || known == HttpStatus.BAD_REQUEST ? "INVALID_INPUT" : known.name();
		return ResponseEntity.status(status).headers(headers).body(ApiError.of(code));
	}

	private static String fieldCode(String constraint) {
		return switch (Objects.requireNonNullElse(constraint, "")) {
			case "NotNull", "NotBlank", "NotEmpty" -> "REQUIRED";
			case "Size" -> "LENGTH";
			case "Min", "Max", "Positive", "PositiveOrZero" -> "RANGE";
			default -> "INVALID";
		};
	}

	/** The error types from the outside in, each with the first line of our own code that it passed through. */
	private static String describe(Throwable e) {
		return Stream.iterate(e, Objects::nonNull, Throwable::getCause)
				.limit(5)
				.map(t -> t.getClass().getName() + Stream.of(t.getStackTrace())
						.filter(frame -> frame.getClassName().startsWith("com.oldbook"))
						.findFirst()
						.map(frame -> " at " + frame)
						.orElse(""))
				.reduce((a, b) -> a + " caused by " + b)
				.orElse("");
	}
}
