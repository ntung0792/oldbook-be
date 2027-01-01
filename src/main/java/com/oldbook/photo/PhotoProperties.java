package com.oldbook.photo;

import java.nio.file.Path;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Set with the PHOTO_DIR environment variable. The web server shows the files in this folder under /photos. The music
 * of the radio has its own folder in it.
 */
@Validated
@ConfigurationProperties("photos")
public record PhotoProperties(@NotNull(message = "PHOTO_DIR must name the folder for photos") Path directory) {
}
