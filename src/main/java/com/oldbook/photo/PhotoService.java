package com.oldbook.photo;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class PhotoService {

	private final JdbcClient jdbc;
	private final PhotoProcessor processor;
	private final Path directory;

	PhotoService(JdbcClient jdbc, PhotoProcessor processor, PhotoProperties properties) throws IOException {
		this.jdbc = jdbc;
		this.processor = processor;
		this.directory = Files.createDirectories(properties.directory());
	}

	/** Saves a photo that does not belong to a book yet. */
	Photo upload(byte[] file) {
		PhotoProcessor.Result result = processor.process(file);
		Photo photo = new Photo(UUID.randomUUID());
		// The row comes first. If writing a file fails, the clean-up still knows what to delete.
		jdbc.sql("INSERT INTO book_photo (id) VALUES (:id)").param("id", photo.id()).update();
		try {
			Files.write(directory.resolve(photo.smallFile()), result.small());
			Files.write(directory.resolve(photo.largeFile()), result.large());
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return photo;
	}

	@Scheduled(fixedDelayString = "PT1H")
	void deleteUnattachedPhotos() throws IOException {
		List<UUID> old = jdbc.sql("""
				SELECT id FROM book_photo WHERE book_id IS NULL AND created_at < now() - interval '24 hours'
				""").query(UUID.class).list();
		for (UUID id : old) {
			// Checked again, because the photo may have been attached to a book in the meantime.
			int deleted = jdbc.sql("DELETE FROM book_photo WHERE id = :id AND book_id IS NULL").param("id", id).update();
			if (deleted == 1) {
				Photo photo = new Photo(id);
				Files.deleteIfExists(directory.resolve(photo.smallFile()));
				Files.deleteIfExists(directory.resolve(photo.largeFile()));
			}
		}
	}
}
