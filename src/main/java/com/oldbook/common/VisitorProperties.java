package com.oldbook.common;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Set with the VISITOR_KEY environment variable. */
@Validated
@ConfigurationProperties("visitor")
public record VisitorProperties(
		@NotNull @Size(min = 32, message = "VISITOR_KEY must have at least 32 characters") String key) {
}
