package com.oldbook.music;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import com.oldbook.IntegrationTest;
import com.oldbook.photo.PhotoProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

@IntegrationTest
class MusicTest {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	MusicService music;

	@Autowired
	PhotoProperties photos;

	@BeforeEach
	void startWithoutMusic() {
		jdbc.sql("DELETE FROM music").update();
	}

	@Test
	void everybodySeesTheMusicInOrder() throws Exception {
		mvc.perform(get("/api/music")).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
		add("  Chiều thu ").andExpect(status().isCreated());
		add("Mưa").andExpect(status().isCreated());

		UUID first = music.all().getFirst().id();
		mvc.perform(get("/api/music"))
				.andExpect(jsonPath("$[0].name").value("Chiều thu"))
				.andExpect(jsonPath("$[1].name").value("Mưa"))
				.andExpect(jsonPath("$[0].seconds").value(10))
				.andExpect(jsonPath("$[0].url").value("/photos/music/" + first + ".mp3"));
		assertThat(Files.readAllBytes(file(first))).isEqualTo(Mp3Test.silence(383));
	}

	@Test
	void refusesOtherFiles() throws Exception {
		owner(multipart("/api/admin/music").file(new MockMultipartFile("file", "a.mp3", "audio/mpeg", new byte[5000]))
				.param("name", "Giả"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MUSIC_INVALID"));
		assertThat(music.all()).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { " ", "12345678901234567890123456789012345678901234567890"
			+ "123456789012345678901234567890123456789012345678901" })
	void needsAName(String name) throws Exception {
		add(name).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields[0].field").value("name"));
		add("Mưa");
		owner(put("/api/admin/music/" + music.all().getFirst().id()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\": \"" + name + "\"}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields[0].field").value("name"));
	}

	@Test
	void renames() throws Exception {
		add("Mưa");
		rename(music.all().getFirst().id()).andExpect(status().isNoContent());
		assertThat(music.all()).extracting(Music::name).containsExactly("Nắng");
		rename(UUID.randomUUID()).andExpect(status().isNotFound());
	}

	@Test
	void changesTheOrder() throws Exception {
		add("A");
		add("B");
		add("C");
		List<UUID> ids = music.all().stream().map(Music::id).toList();
		order(ids.get(2), ids.get(0), ids.get(1)).andExpect(status().isNoContent());
		assertThat(music.all()).extracting(Music::name).containsExactly("C", "A", "B");

		// A new piece still comes last.
		add("D");
		assertThat(music.all()).extracting(Music::name).containsExactly("C", "A", "B", "D");
		// This page does not know about D, or has a piece twice.
		order(ids.get(0), ids.get(1), ids.get(2)).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("MUSIC_CHANGED"));
		order(ids.get(0), ids.get(0), ids.get(1), ids.get(2)).andExpect(status().isConflict());
		assertThat(music.all()).extracting(Music::name).containsExactly("C", "A", "B", "D");
	}

	@Test
	void deletesTheFileToo() throws Exception {
		add("Mưa");
		UUID id = music.all().getFirst().id();
		owner(delete("/api/admin/music/" + id)).andExpect(status().isNoContent());
		assertThat(music.all()).isEmpty();
		assertThat(file(id)).doesNotExist();
		owner(delete("/api/admin/music/" + id)).andExpect(status().isNoContent());
	}

	@Test
	void onlyTheOwnerChangesTheMusic() throws Exception {
		String id = UUID.randomUUID().toString();
		for (var request : List.of(
				multipart("/api/admin/music").file(new MockMultipartFile("file", Mp3Test.silence(3))).param("name", "A"),
				put("/api/admin/music/" + id), put("/api/admin/music-order"), delete("/api/admin/music/" + id))) {
			mvc.perform(request.with(csrf())).andExpect(status().isUnauthorized());
			mvc.perform(request.with(user("customer").roles("CUSTOMER"))).andExpect(status().isUnauthorized());
		}
	}

	private ResultActions add(String name) throws Exception {
		return owner(multipart("/api/admin/music").file(new MockMultipartFile("file", Mp3Test.silence(383)))
				.param("name", name));
	}

	private ResultActions rename(UUID id) throws Exception {
		return owner(put("/api/admin/music/" + id).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\": \"Nắng\"}"));
	}

	private ResultActions order(UUID... ids) throws Exception {
		return owner(put("/api/admin/music-order").contentType(MediaType.APPLICATION_JSON)
				.content("{\"ids\": [\"" + String.join("\", \"", List.of(ids).stream().map(UUID::toString).toList())
						+ "\"]}"));
	}

	private ResultActions owner(AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
		return mvc.perform(request.with(user("owner").roles("OWNER")).with(csrf()));
	}

	private Path file(UUID id) {
		return photos.directory().resolve("music").resolve(Music.file(id));
	}
}
