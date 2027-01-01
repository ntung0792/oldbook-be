package com.oldbook.music;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import com.oldbook.common.ApiException;
import com.oldbook.common.Text;
import com.oldbook.photo.PhotoProperties;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The files are in a folder beside the photos, so the web server shows them and the backup has them too. */
@Service
class MusicService {

	private final JdbcClient jdbc;
	private final Path directory;

	MusicService(JdbcClient jdbc, PhotoProperties photos) throws IOException {
		this.jdbc = jdbc;
		this.directory = Files.createDirectories(photos.directory().resolve("music"));
	}

	/** In the order of the owner. */
	List<Music> all() {
		return jdbc.sql("SELECT id, name, seconds FROM music ORDER BY position, id")
				.query((row, number) -> new Music(row.getObject("id", UUID.class), row.getString("name"),
						row.getInt("seconds")))
				.list();
	}

	/** Adds the piece at the end of the list. When the file cannot be written, the row is taken back. */
	@Transactional
	public void add(String name, byte[] file) {
		int seconds = Mp3.seconds(file);
		if (seconds == 0) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "MUSIC_INVALID");
		}
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO music (id, name, seconds, position)
				SELECT :id, :name, :seconds, coalesce(max(position) + 1, 0) FROM music
				""")
				.param("id", id).param("name", Text.clean(name)).param("seconds", seconds).update();
		try {
			Files.write(directory.resolve(Music.file(id)), file);
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	void rename(UUID id, String name) {
		int renamed = jdbc.sql("UPDATE music SET name = :name WHERE id = :id")
				.param("name", Text.clean(name)).param("id", id).update();
		if (renamed == 0) {
			throw ApiException.notFound();
		}
	}

	/** The list must have every piece exactly once. Otherwise another page has changed the music in the meantime. */
	@Transactional
	public void order(List<UUID> ids) {
		List<UUID> saved = jdbc.sql("SELECT id FROM music FOR UPDATE").query(UUID.class).list();
		if (ids.size() != saved.size() || !new HashSet<>(ids).equals(new HashSet<>(saved))) {
			throw new ApiException(HttpStatus.CONFLICT, "MUSIC_CHANGED");
		}
		for (int position = 0; position < ids.size(); position++) {
			jdbc.sql("UPDATE music SET position = :position WHERE id = :id")
					.param("position", position).param("id", ids.get(position)).update();
		}
	}

	/** If the file cannot be deleted, the row stays too, so the owner can try again. */
	@Transactional
	public void delete(UUID id) {
		jdbc.sql("DELETE FROM music WHERE id = :id").param("id", id).update();
		try {
			Files.deleteIfExists(directory.resolve(Music.file(id)));
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
