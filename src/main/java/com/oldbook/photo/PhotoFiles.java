package com.oldbook.photo;

import java.nio.file.Path;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Serves covers. A changed cover gets a new name, so browsers may keep each file for good. */
@Configuration
class PhotoFiles implements WebMvcConfigurer {

	private final String location;

	PhotoFiles(@Value("${photos.dir}") Path folder) {
		String uri = folder.toAbsolutePath().normalize().toUri().toString();
		this.location = uri.endsWith("/") ? uri : uri + "/";
	}

	@Override
	public void addResourceHandlers(ResourceHandlerRegistry registry) {
		registry.addResourceHandler("/photos/*.jpg").addResourceLocations(location)
				.setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable());
	}
}
