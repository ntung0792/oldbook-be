package com.oldbook.owner;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.mock.env.MockEnvironment;

class SetOwnerCommandTest {

	private final OwnerService owners = mock();

	@Test
	void ignoresAPasswordGivenAsAnArgument() {
		// Spring turns arguments into properties, so this is what --OWNER_PASSWORD=... looks like to the command.
		var environment = new MockEnvironment()
				.withProperty("username", "owner")
				.withProperty("OWNER_PASSWORD", "a long enough password");
		assertThatThrownBy(() -> new SetOwnerCommand(owners, environment).run(new DefaultApplicationArguments()))
				.hasMessageContaining("Set OWNER_PASSWORD");
		verifyNoInteractions(owners);
	}
}
