package com.oldbook.signin;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Set with the TOKEN_KEY environment variable. Whoever knows it can sign in as anybody. */
@Validated
@ConfigurationProperties("token")
record TokenProperties(
		@NotNull @Size(min = 32, message = "TOKEN_KEY must be a random secret of at least 32 characters") String key) {
}
