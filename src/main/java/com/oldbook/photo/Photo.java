package com.oldbook.photo;

import java.util.UUID;

/** A saved photo. The random id is also the file name. */
public record Photo(UUID id) {

	String smallFile() {
		return id + "-480.jpg";
	}

	String largeFile() {
		return id + "-1600.jpg";
	}

	public String smallUrl() {
		return "/photos/" + smallFile();
	}

	public String largeUrl() {
		return "/photos/" + largeFile();
	}
}
