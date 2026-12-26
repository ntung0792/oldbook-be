package com.oldbook;

import java.util.TimeZone;

import com.oldbook.common.RequiredSettings;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@ConfigurationPropertiesScan
@SpringBootApplication
public class OldBookApplication {

	static {
		// UTC everywhere. PostgreSQL also rejects some Windows zone names, such as Asia/Saigon.
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
	}

	public static void main(String[] args) {
		SpringApplication application = new SpringApplication(OldBookApplication.class);
		application.addListeners(new RequiredSettings());
		application.run(args);
	}
}
