package com.oldbook.music;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

/** One piece of music. NotNull tells the API description that these values are always present. */
record Music(@NotNull UUID id, @NotNull String name, @NotNull Integer seconds, @NotNull String url) {

	Music(UUID id, String name, Integer seconds) {
		this(id, name, seconds, "/photos/music/" + file(id));
	}

	static String file(UUID id) {
		return id + ".mp3";
	}
}
