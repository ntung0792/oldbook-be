package com.oldbook;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class OldBookApplication {

	static {
		// UTC everywhere. PostgreSQL also rejects some Windows zone names, such as Asia/Saigon.
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
	}

	public static void main(String[] args) {
		SpringApplication.run(OldBookApplication.class, args);
	}
}
