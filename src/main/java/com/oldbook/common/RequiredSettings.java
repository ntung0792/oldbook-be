package com.oldbook.common;

import java.util.List;

import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;

/** Stops the start-up and names the setting when a secret is missing. */
public class RequiredSettings implements ApplicationListener<ApplicationEnvironmentPreparedEvent> {

	public static final List<String> NAMES = List.of("DB_PASSWORD", "ADMIN_USERNAME", "ADMIN_PASSWORD_HASH");

	@Override
	public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
		List<String> missing = NAMES.stream()
				.filter(name -> event.getEnvironment().getProperty(name, "").isBlank())
				.toList();
		if (!missing.isEmpty()) {
			throw new IllegalStateException("Missing required settings: " + String.join(", ", missing));
		}
	}
}
