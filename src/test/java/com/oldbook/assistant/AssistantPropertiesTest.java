package com.oldbook.assistant;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class AssistantPropertiesTest {

	@Test
	void theChatbotNeedsBothTheSwitchAndAKey() {
		assertThat(ready("true", "")).isFalse();
		assertThat(ready("true", " ")).isFalse();
		assertThat(ready("false", "a-key")).isFalse();
		assertThat(ready("true", "a-key")).isTrue();
	}

	private static boolean ready(String enabled, String key) {
		var environment = new MockEnvironment().withProperty("assistant.enabled", enabled)
				.withProperty("assistant.api-key", key);
		return Binder.get(environment).bind("assistant", AssistantProperties.class).get().ready();
	}
}
