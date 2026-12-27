package com.oldbook.store;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Set with the STORE_MODE environment variable. There is no default, so a forgotten mode stops the server. */
@Validated
@ConfigurationProperties("store")
public record StoreProperties(@NotNull(message = "STORE_MODE must be 'demo' or 'real'") StoreMode mode) {
}
