package com.oldbook;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class OldBookApplication {

	public static void main(String[] args) {
		// Times are stored in UTC. PostgreSQL also refuses some older zone names, such as Asia/Saigon on Windows.
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
		SpringApplication.run(OldBookApplication.class, args);
	}
}
