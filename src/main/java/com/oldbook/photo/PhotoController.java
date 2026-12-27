package com.oldbook.photo;

import java.io.IOException;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
class PhotoController {

	/** NotNull tells the API description that these values are always present. */
	record UploadedPhoto(@NotNull UUID id, @NotNull String smallUrl, @NotNull String largeUrl) {
	}

	private final PhotoService photos;

	PhotoController(PhotoService photos) {
		this.photos = photos;
	}

	@PostMapping(path = "/api/admin/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	UploadedPhoto upload(@RequestPart MultipartFile file) throws IOException {
		Photo photo = photos.upload(file.getBytes());
		return new UploadedPhoto(photo.id(), photo.smallUrl(), photo.largeUrl());
	}
}
