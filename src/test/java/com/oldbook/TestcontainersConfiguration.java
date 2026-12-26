package com.oldbook;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	@Bean
	@ConditionalOnProperty(name = "real-openai", havingValue = "false", matchIfMissing = true)
	OpenAiStandIn openAiStandIn() {
		return new OpenAiStandIn();
	}

	@Bean
	@ConditionalOnBean(OpenAiStandIn.class)
	DynamicPropertyRegistrar assistantAddress(OpenAiStandIn standIn) {
		return registry -> registry.add("assistant.base-url", standIn::url);
	}

	@Bean
	@ServiceConnection
	PostgreSQLContainer postgres() {
		return new PostgreSQLContainer(
				DockerImageName.parse("pgvector/pgvector:1.0.0-pg18").asCompatibleSubstituteFor("postgres"));
	}
}
