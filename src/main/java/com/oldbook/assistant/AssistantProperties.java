package com.oldbook.assistant;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("assistant")
record AssistantProperties(boolean enabled, String apiKey, String baseUrl, String embeddingModel, String chatModel,
		String reasoningEffort, BigDecimal monthlyLimitUsd, Map<String, Price> prices, Duration timeout,
		int maxSimultaneousQuestions, double maxDistance, int questionsPerSession, int questionsPerMinute,
		int questionsPerDay) {

	/** USD per million tokens. */
	record Price(BigDecimal input, BigDecimal output) {
	}

	boolean ready() {
		return enabled && apiKey != null && !apiKey.isBlank();
	}

	@Override
	public String toString() {
		return "AssistantProperties[enabled=" + enabled + ", chatModel=" + chatModel + "]"; // never the key
	}
}
