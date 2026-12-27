package com.oldbook.owner;

import com.oldbook.common.Command;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Creates the owner account or resets a forgotten password: --command=set-owner --username=... */
@Component
@ConditionalOnProperty(name = "command", havingValue = "set-owner")
class SetOwnerCommand implements Command {

	private final OwnerService owners;
	private final Environment environment;

	SetOwnerCommand(OwnerService owners, Environment environment) {
		this.owners = owners;
		this.environment = environment;
	}

	@Override
	public void run(ApplicationArguments arguments) {
		OwnerAccount account = OwnerAccount.read(environment);
		owners.setOwner(account.username(), account.password());
		System.out.println("The owner account is ready. All sessions of the owner were signed out.");
	}
}
