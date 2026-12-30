package com.oldbook.ai;

import java.io.InterruptedIOException;
import java.net.http.HttpTimeoutException;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.anthropic.errors.AnthropicServiceException;
import com.openai.errors.OpenAIServiceException;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;

/** Reads what went wrong from the errors of the different AI services. */
public final class AiErrors {

	/** The errors for Ollama have the status only at the beginning of the message, for example "404 - ...". */
	private static final Pattern STATUS = Pattern.compile("^\\d{3}\\b");

	private AiErrors() {
	}

	/** A short reason for the log. Never the message of the error, because it can repeat a part of the key or text. */
	public static String reason(Throwable error) {
		if (error instanceof OpenAIServiceException e) {
			return "status " + e.statusCode() + " " + code(e.code().orElse(""));
		}
		if (error instanceof AnthropicServiceException e) {
			return "status " + e.statusCode() + " " + code(e.errorType().map(Object::toString).orElse(""));
		}
		if (isFromOllama(error)) {
			OptionalInt status = status(error);
			return "status " + (status.isPresent() ? status.getAsInt() : "(unknown)");
		}
		return isTooSlow(error) ? "too slow" : cause(error).getClass().getSimpleName();
	}

	/** Empty when the service did not answer at all. */
	public static OptionalInt status(Throwable error) {
		if (error instanceof OpenAIServiceException e) {
			return OptionalInt.of(e.statusCode());
		}
		if (error instanceof AnthropicServiceException e) {
			return OptionalInt.of(e.statusCode());
		}
		if (isFromOllama(error)) {
			Matcher status = STATUS.matcher(String.valueOf(error.getMessage()));
			return status.find() ? OptionalInt.of(Integer.parseInt(status.group())) : OptionalInt.empty();
		}
		return OptionalInt.empty();
	}

	/** Also when the service cannot be reached in time. */
	public static boolean isTooSlow(Throwable error) {
		return cause(error) instanceof InterruptedIOException || cause(error) instanceof HttpTimeoutException;
	}

	private static boolean isFromOllama(Throwable error) {
		return error instanceof TransientAiException || error instanceof NonTransientAiException;
	}

	private static Throwable cause(Throwable error) {
		return error.getCause() == null ? error : error.getCause();
	}

	private static String code(String code) {
		return code.matches("[a-z_]{1,50}") ? code : "(no code)";
	}
}
