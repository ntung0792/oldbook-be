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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PhotoService {

	private static final Logger log = LoggerFactory.getLogger(PhotoService.class);

	private final JdbcClient jdbc;
	private final TransactionTemplate transaction;
	private final PhotoProcessor processor;
	private final Path directory;

	PhotoService(JdbcClient jdbc, TransactionTemplate transaction, PhotoProcessor processor,
			PhotoProperties properties) throws IOException {
		this.jdbc = jdbc;
		this.transaction = transaction;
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
		release(List.of(bookId));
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

	/** Takes all photos away from these books. The photos are deleted later. */
	@Transactional
	public void release(Collection<Long> bookIds) {
		if (bookIds.isEmpty()) {
			return;
		}
		// The new time gives the photos another day, because an open page may still show them.
		jdbc.sql("UPDATE book_photo SET book_id = NULL, position = NULL, created_at = now() WHERE book_id IN (:books)")
				.param("books", bookIds).update();
	}

	@Scheduled(fixedDelayString = "PT1H")
	public void deleteUnattachedPhotos() {
		List<UUID> old = jdbc.sql("""
				SELECT id FROM book_photo WHERE book_id IS NULL AND created_at < now() - interval '24 hours'
				""").query(UUID.class).list();
		for (UUID id : old) {
			try {
				transaction.executeWithoutResult(status -> deleteUnlessAttached(new Photo(id)));
			}
			catch (UncheckedIOException e) {
				log.warn("Could not delete the files of photo {}. The next clean-up tries again.", id);
			}
		}
	}

	/** If a file cannot be deleted, the row stays too, so the next clean-up finds the photo again. */
	private void deleteUnlessAttached(Photo photo) {
		// Checked again, because the photo may have been attached to a book in the meantime.
		int deleted = jdbc.sql("DELETE FROM book_photo WHERE id = :id AND book_id IS NULL")
				.param("id", photo.id()).update();
		if (deleted == 1) {
			try {
				Files.deleteIfExists(directory.resolve(photo.smallFile()));
				Files.deleteIfExists(directory.resolve(photo.largeFile()));
			}
			catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}
	}
}
