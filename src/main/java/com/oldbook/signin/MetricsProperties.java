package com.oldbook.signin;

import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Set with the METRICS_KEY environment variable. Without a key, nobody can read the measurements. */
@Validated
@ConfigurationProperties("metrics")
record MetricsProperties(
		@Pattern(regexp = "|.{32,}", message = "METRICS_KEY must be empty or have at least 32 characters") String key) {
}
