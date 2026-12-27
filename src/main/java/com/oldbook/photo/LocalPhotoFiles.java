package com.oldbook.photo;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Shows photos during development. On a server, the web server does this. */
@Configuration
@Profile("local")
class LocalPhotoFiles implements WebMvcConfigurer {

	private final PhotoProperties properties;

	LocalPhotoFiles(PhotoProperties properties) {
		this.properties = properties;
	}

	@Override
	public void addResourceHandlers(ResourceHandlerRegistry registry) {
		registry.addResourceHandler("/photos/**").addResourceLocations(properties.directory().toUri().toString());
	}
}
