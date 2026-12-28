package com.oldbook.customer;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param clientId set with the GOOGLE_CLIENT_ID environment variable. It is public. Empty turns Google sign-in off.
 * @param keysUrl where Google publishes the keys that check its signatures
 */
@Validated
@ConfigurationProperties("google")
record GoogleProperties(String clientId, @NotBlank String keysUrl) {

	boolean enabled() {
		return clientId != null && !clientId.isBlank();
	}
}
