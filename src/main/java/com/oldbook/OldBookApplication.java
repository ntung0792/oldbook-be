package com.oldbook;

import java.util.TimeZone;

import com.oldbook.common.Command;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.core.env.SimpleCommandLinePropertySource;
import org.springframework.scheduling.annotation.EnableScheduling;

// The excluded class would create an extra user with a generated password.
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@ConfigurationPropertiesScan
@EnableScheduling
public class OldBookApplication {

	/** Starts the server, or runs one command and stops when --command=... is given. */
	public static void main(String[] args) {
		// Times are stored in UTC. PostgreSQL also refuses some older zone names, such as Asia/Saigon on Windows.
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));

		SpringApplication application = new SpringApplication(OldBookApplication.class);
		if (!new SimpleCommandLinePropertySource(args).containsProperty("command")) {
			application.run(args);
			return;
		}
		application.setWebApplicationType(WebApplicationType.NONE);
		var context = application.run(args);
		boolean found = context.getBeanProvider(Command.class).stream().findAny().isPresent();
		if (!found) {
			System.err.println("Unknown command");
		}
		System.exit(SpringApplication.exit(context, () -> found ? 0 : 1));
	}
}
