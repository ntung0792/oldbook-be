package com.oldbook.photo;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.oldbook.common.ApiException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
	public Photo upload(byte[] file) {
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

	/** The photos of each book in order, starting with the cover. */
	public Map<Long, List<Photo>> ofBooks(Collection<Long> bookIds) {
		Map<Long, List<Photo>> result = new HashMap<>();
		bookIds.forEach(id -> result.put(id, new ArrayList<>()));
		if (!bookIds.isEmpty()) {
			jdbc.sql("SELECT id, book_id FROM book_photo WHERE book_id IN (:books) ORDER BY position")
					.param("books", bookIds)
					.query((row, number) -> result.get(row.getLong("book_id"))
							.add(new Photo(row.getObject("id", UUID.class))))
					.list();
		}
		return result;
	}

	/** Gives a book exactly these photos, in this order. Photos it no longer uses are deleted later. */
	@Transactional
	public void attach(long bookId, List<UUID> photoIds) {
		// The new time gives removed photos another day, because an open page may still show them.
		jdbc.sql("UPDATE book_photo SET book_id = NULL, position = NULL, created_at = now() WHERE book_id = :book")
				.param("book", bookId).update();
		for (int position = 0; position < photoIds.size(); position++) {
			int attached = jdbc.sql("""
					UPDATE book_photo SET book_id = :book, position = :position WHERE id = :id AND book_id IS NULL
					""")
					.param("book", bookId)
					.param("position", position)
					.param("id", photoIds.get(position))
					.update();
			if (attached == 0) {
				// Unknown, deleted, listed twice, or used by another book.
				throw ApiException.invalid("photoIds", "INVALID");
			}
		}
	}

	@Scheduled(fixedDelayString = "PT1H")
	public void deleteUnattachedPhotos() throws IOException {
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
