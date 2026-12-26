package com.oldbook.common;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.bootstrap.DefaultBootstrapContext;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequiredSettingsTest {

	private final MockEnvironment environment = new MockEnvironment();

	@Test
	void namesEveryMissingSetting() {
		var error = assertThatThrownBy(this::check);
		RequiredSettings.NAMES.forEach(error::hasMessageContaining);
		RequiredSettings.NAMES.forEach(name -> environment.setProperty(name, "x"));
		assertThatCode(this::check).doesNotThrowAnyException();
	}

	private void check() {
		new RequiredSettings().onApplicationEvent(new ApplicationEnvironmentPreparedEvent(
				new DefaultBootstrapContext(), new SpringApplication(), new String[0], environment));
	}
}
