package com.oldbook.common;

import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;

/** Every error leaves the API as an RFC 9457 problem with a Vietnamese message. */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

	@ExceptionHandler(ApiException.class)
	ResponseEntity<Object> handleApi(ApiException ex) {
		return respond(ex.status(), ex.getMessage(), ex.errors(), HttpHeaders.EMPTY);
	}

	/** Two saves at the same moment: the second one is refused. */
	@ExceptionHandler(OptimisticLockingFailureException.class)
	ResponseEntity<Object> handleConcurrentEdit(OptimisticLockingFailureException ex) {
		return respond(HttpStatus.CONFLICT, "Sách đã được sửa ở nơi khác. Vui lòng tải lại trang.", List.of(),
				HttpHeaders.EMPTY);
	}

	@ExceptionHandler(Exception.class)
	ResponseEntity<Object> handleUnexpected(Exception ex) {
		return unexpected(ex, HttpHeaders.EMPTY);
	}

	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<FieldMessage> errors = ex.getFieldErrors().stream()
				.map(e -> new FieldMessage(e.getField(), e.getDefaultMessage()))
				.toList();
		return respond(HttpStatus.BAD_REQUEST, "Vui lòng kiểm tra lại thông tin.", errors, headers);
	}

	@Override
	protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<FieldMessage> errors = List.of();
		if (ex.getCause() instanceof JacksonException json && !json.getPath().isEmpty()) {
			String field = json.getPath().getLast().getPropertyName();
			if (field != null) {
				errors = List.of(new FieldMessage(field, "Giá trị không hợp lệ."));
			}
		}
		return respond(HttpStatus.BAD_REQUEST, "Dữ liệu gửi lên không hợp lệ.", errors, headers);
	}

	@Override
	protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
			HttpStatusCode status, WebRequest request) {
		if (status.is5xxServerError()) {
			return unexpected(ex, headers);
		}
		String message = switch (status.value()) {
			case 404 -> "Không tìm thấy nội dung.";
			case 405 -> "Thao tác không được hỗ trợ.";
			case 413 -> "Tệp quá lớn.";
			default -> "Yêu cầu không hợp lệ.";
		};
		return respond(status, message, List.of(), headers);
	}

	private ResponseEntity<Object> unexpected(Exception ex, HttpHeaders headers) {
		String code = UUID.randomUUID().toString().substring(0, 8);
		log.error("Unexpected error {}", code, ex);
		ProblemDetail problem = problem(HttpStatus.INTERNAL_SERVER_ERROR,
				"Có lỗi xảy ra. Vui lòng thử lại sau. Mã lỗi: " + code, List.of());
		problem.setProperty("code", code);
		return new ResponseEntity<>(problem, headers, HttpStatus.INTERNAL_SERVER_ERROR);
	}

	private static ResponseEntity<Object> respond(HttpStatusCode status, String message, List<FieldMessage> errors,
			HttpHeaders headers) {
		return new ResponseEntity<>(problem(status, message, errors), headers, status);
	}

	private static ProblemDetail problem(HttpStatusCode status, String message, List<FieldMessage> errors) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, message);
		problem.setProperty("errors", errors);
		return problem;
	}
}
