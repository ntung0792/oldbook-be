package com.oldbook;

import org.springframework.boot.SpringApplication;

/** Runs the backend with a throw-away database: {@code mvnw spring-boot:test-run}. */
public class LocalApplication {

	public static void main(String[] args) {
		System.setProperty("DB_PASSWORD", "provided-by-testcontainers");
		SpringApplication.from(OldBookApplication::main).with(TestcontainersConfiguration.class).run(args);
	}
}
