package com.oldbook.demo;

import java.io.IOException;

import com.oldbook.common.Command;
import com.oldbook.owner.OwnerAccount;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Puts the demo back to its first state: --command=reset-demo --username=... */
@Component
@ConditionalOnProperty(name = "command", havingValue = "reset-demo")
class ResetDemoCommand implements Command {

	private final DemoReset demo;
	private final Environment environment;

	ResetDemoCommand(DemoReset demo, Environment environment) {
		this.demo = demo;
		this.environment = environment;
	}

	@Override
	public void run(ApplicationArguments arguments) throws IOException {
		demo.reset(OwnerAccount.read(environment));
		System.out.println("The demo has its sample data again. All orders and changes are gone, and everybody is signed out.");
	}
}
