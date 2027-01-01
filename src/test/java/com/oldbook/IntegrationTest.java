package com.oldbook;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/** Runs the whole server against a real PostgreSQL. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
		properties = { "VISITOR_KEY=test-key-test-key-test-key-test-key",
				"TOKEN_KEY=" + IntegrationTest.TOKEN_KEY, "METRICS_KEY=" + IntegrationTest.METRICS_KEY, "PHOTO_DIR=target/test-photos",
				// Tests publish no measurements without this.
				"management.prometheus.metrics.export.enabled=true" })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
public @interface IntegrationTest {

	String TOKEN_KEY = "test-token-key-test-token-key-test";
	String METRICS_KEY = "test-metrics-key-test-metrics-key";
}
