package com.oldbook;

import java.util.List;

import org.springframework.boot.SpringApplication;

/** Runs the backend with a throw-away database and a stand-in for OpenAI: {@code mvnw spring-boot:test-run}. */
public class LocalApplication {

	public static void main(String[] args) throws Exception {
		if (List.of(args).contains("quality-check")) {
			QualityCheck.run();
			return;
		}
		System.setProperty("DB_PASSWORD", "provided-by-testcontainers");
		// Same local-only account as the tests: admin / mat-khau-thu
		System.setProperty("ADMIN_USERNAME", "admin");
		System.setProperty("ADMIN_PASSWORD_HASH", "$2a$05$jwYHK3e7eicRnhz/X3YK/upZVs6j0bnbsBNdTACdvP4taMTd.qVJW");
		System.setProperty("assistant.sync-interval", "1s");
		System.setProperty("assistant.questions-per-minute", "1000");
		System.setProperty("assistant.questions-per-day", "1000");
		System.setProperty("assistant.questions-per-session", "4");
		SpringApplication.from(OldBookApplication::main).with(TestcontainersConfiguration.class).run(args);
	}
}
