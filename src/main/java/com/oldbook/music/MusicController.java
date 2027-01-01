package com.oldbook.music;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api")
class MusicController {

	record NameInput(@NotBlank @Size(max = 100) String name) {
	}

	record OrderInput(@NotNull List<@NotNull UUID> ids) {
	}

	private final MusicService music;

	MusicController(MusicService music) {
		this.music = music;
	}

	@GetMapping("/music")
	List<Music> list() {
		return music.all();
	}

	@PostMapping(path = "/admin/music", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	void add(@RequestParam @NotBlank @Size(max = 100) String name, @RequestPart MultipartFile file) throws IOException {
		music.add(name, file.getBytes());
	}

	@PutMapping("/admin/music/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void rename(@PathVariable UUID id, @Valid @RequestBody NameInput input) {
		music.rename(id, input.name());
	}

	@PutMapping("/admin/music-order")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void order(@Valid @RequestBody OrderInput input) {
		music.order(input.ids());
	}

	@DeleteMapping("/admin/music/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable UUID id) {
		music.delete(id);
	}
}
