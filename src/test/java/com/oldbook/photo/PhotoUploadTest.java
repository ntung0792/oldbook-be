package com.oldbook.photo;

import static com.oldbook.Csrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import javax.imageio.ImageIO;

import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.GpsDirectory;
import com.jayway.jsonpath.JsonPath;
import com.oldbook.IntegrationTest;
import com.oldbook.owner.OwnerService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
class PhotoUploadTest {

	static final int TEN_MB = 10 * 1024 * 1024;

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PhotoService photos;

	@Autowired
	PhotoProperties properties;

	@Autowired
	OwnerService owners;

	@LocalServerPort
	int port;

	@ParameterizedTest
	@ValueSource(strings = { "jpg", "png", "webp" })
	void acceptsEveryFormat(String format) throws Exception {
		Photo photo = uploaded(sample(format));
		BufferedImage saved = ImageIO.read(file(photo.largeFile()).toFile());
		assertThat(saved.getWidth()).isEqualTo(60);
		expectColor(saved, 10, 20, Color.RED);
		expectColor(saved, 50, 20, Color.BLUE);
		assertThat(Files.readAllBytes(file(photo.smallFile()))).startsWith(0xFF, 0xD8);
	}

	@Test
	void savesTwoSizes() throws Exception {
		Photo photo = uploaded(encode(redAndBlue(8000, 6000), "jpg"));
		BufferedImage large = ImageIO.read(file(photo.largeFile()).toFile());
		BufferedImage small = ImageIO.read(file(photo.smallFile()).toFile());
		assertThat(large.getWidth()).isEqualTo(1600);
		assertThat(large.getHeight()).isEqualTo(1200);
		assertThat(small.getWidth()).isEqualTo(480);
		assertThat(small.getHeight()).isEqualTo(360);
	}

	@Test
	void turnsThePhotoTheRightWayUpAndRemovesTheLocation() throws Exception {
		byte[] sideways = withDetails(sample("jpg"));
		var before = ImageMetadataReader.readMetadata(new ByteArrayInputStream(sideways));
		assertThat(before.getFirstDirectoryOfType(GpsDirectory.class)).isNotNull();

		Photo photo = uploaded(sideways);
		for (String name : new String[] { photo.smallFile(), photo.largeFile() }) {
			BufferedImage saved = ImageIO.read(file(name).toFile());
			assertThat(saved.getHeight()).isEqualTo(60);
			expectColor(saved, 20, 10, Color.RED);
			expectColor(saved, 20, 50, Color.BLUE);

			var after = ImageMetadataReader.readMetadata(file(name).toFile());
			assertThat(after.getFirstDirectoryOfType(GpsDirectory.class)).isNull();
			assertThat(after.getFirstDirectoryOfType(ExifIFD0Directory.class)).isNull();
		}
	}

	@Test
	void measuresTheWidthOfASidewaysPhotoAfterTurningIt() throws Exception {
		Photo photo = uploaded(withDetails(encode(redAndBlue(8000, 6000), "jpg")));
		BufferedImage large = ImageIO.read(file(photo.largeFile()).toFile());
		assertThat(large.getWidth()).isEqualTo(1600);
		assertThat(large.getHeight()).isEqualTo(2133);
		expectColor(large, 800, 100, Color.RED);
		expectColor(large, 800, 2000, Color.BLUE);
	}

	@Test
	void makesTransparentPartsWhite() throws Exception {
		Photo photo = uploaded(encode(new BufferedImage(20, 20, BufferedImage.TYPE_INT_ARGB), "png"));
		expectColor(ImageIO.read(file(photo.largeFile()).toFile()), 10, 10, Color.WHITE);
	}

	@Test
	void refusesOtherFiles() throws Exception {
		upload("This is text in a file named photo.jpg".getBytes(StandardCharsets.UTF_8)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("PHOTO_INVALID"));
		upload(encode(redAndBlue(60, 40), "gif")).andExpect(jsonPath("$.code").value("PHOTO_INVALID"));
		upload(new byte[0]).andExpect(jsonPath("$.code").value("PHOTO_INVALID"));
	}

	@ParameterizedTest
	@ValueSource(strings = { "jpg", "png", "webp" })
	void refusesDamagedImages(String format) throws Exception {
		byte[] whole = sample(format);
		upload(Arrays.copyOf(whole, whole.length * 2 / 3)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("PHOTO_INVALID"));
	}

	@Test
	void refusesMoreThanSixtyMegapixels() throws Exception {
		upload(encode(new BufferedImage(10_000, 6_001, BufferedImage.TYPE_BYTE_BINARY), "png"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("PHOTO_TOO_MANY_PIXELS"));
	}

	@Test
	void isForTheOwnerOnly() throws Exception {
		mvc.perform(multipart("/api/admin/photos").file(new MockMultipartFile("file", sample("jpg"))).with(csrf()))
				.andExpect(status().isUnauthorized());
	}

	/** The size limit belongs to the real server, so this uses a real connection. */
	@Test
	void acceptsTenMegabytesAndRefusesMore() throws Exception {
		owners.setOwner("owner", "a long password");
		String session = send("/api/admin/session", "XSRF-TOKEN=t", "application/json",
				"{\"username\":\"owner\",\"password\":\"a long password\"}".getBytes(StandardCharsets.UTF_8))
				.headers().allValues("Set-Cookie").stream()
				.filter(cookie -> cookie.startsWith("owner-session=")).findFirst().orElseThrow().split(";")[0];

		// Anything after the end of a JPEG is ignored.
		byte[] largest = Arrays.copyOf(sample("jpg"), TEN_MB);
		assertThat(sendPhoto(session, largest).statusCode()).isEqualTo(201);
		HttpResponse<String> refused = sendPhoto(session, Arrays.copyOf(largest, TEN_MB + 1));
		assertThat(refused.statusCode()).isEqualTo(413);
		assertThat(refused.body()).contains("PHOTO_TOO_LARGE");
		assertThat(sendPhoto(session, new byte[2 * TEN_MB]).body()).contains("PHOTO_TOO_LARGE");
	}

	@Test
	void deletesPhotosThatWereNotAttachedWithinADay() throws Exception {
		Photo recent = uploaded(sample("jpg"));
		Photo old = uploaded(sample("jpg"));
		Photo attached = uploaded(sample("jpg"));
		jdbc.sql("UPDATE book_photo SET created_at = now() - interval '25 hours' WHERE id IN (:old, :attached)")
				.param("old", old.id()).param("attached", attached.id()).update();
		long book = jdbc.sql("""
				WITH c AS (INSERT INTO category (name) VALUES ('Ảnh') RETURNING id)
				INSERT INTO book (title, author, category_id, condition, price, quantity, visible, search_text)
				SELECT 'a', 'b', id, 'GOOD', 1000, 1, true, 'a b' FROM c RETURNING id
				""").query(Long.class).single();
		photos.attach(book, List.of(attached.id()));

		photos.deleteUnattachedPhotos();
		assertThat(file(old.smallFile())).doesNotExist();
		assertThat(file(old.largeFile())).doesNotExist();
		assertThat(file(recent.largeFile())).exists();
		assertThat(file(attached.largeFile())).exists();
		assertThat(rows(old)).isZero();
	}

	@Test
	void triesAgainWhenAFileCouldNotBeDeleted() throws Exception {
		Photo stuck = uploaded(sample("jpg"));
		Photo other = uploaded(sample("jpg"));
		jdbc.sql("UPDATE book_photo SET created_at = now() - interval '26 hours' WHERE id = :id")
				.param("id", stuck.id()).update();
		jdbc.sql("UPDATE book_photo SET created_at = now() - interval '25 hours' WHERE id = :id")
				.param("id", other.id()).update();
		// No system can delete a folder that is not empty, so this stands in for a disk error.
		Path file = file(stuck.largeFile());
		Files.delete(file);
		Path inside = Files.createFile(Files.createDirectory(file).resolve("inside"));

		photos.deleteUnattachedPhotos();
		assertThat(rows(stuck)).isEqualTo(1);
		assertThat(rows(other)).isZero();
		assertThat(file(other.largeFile())).doesNotExist();

		Files.delete(inside);
		photos.deleteUnattachedPhotos();
		assertThat(rows(stuck)).isZero();
		assertThat(file).doesNotExist();
	}

	private int rows(Photo photo) {
		return jdbc.sql("SELECT count(*) FROM book_photo WHERE id = :id").param("id", photo.id())
				.query(Integer.class).single();
	}

	private ResultActions upload(byte[] content) throws Exception {
		return mvc.perform(multipart("/api/admin/photos").file(new MockMultipartFile("file", content))
				.with(user("owner").roles("OWNER")).with(csrf()));
	}

	private Photo uploaded(byte[] content) throws Exception {
		String answer = upload(content).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		Photo photo = new Photo(UUID.fromString(JsonPath.read(answer, "$.id")));
		assertThat(JsonPath.<String>read(answer, "$.smallUrl")).isEqualTo("/photos/" + photo.smallFile());
		assertThat(JsonPath.<String>read(answer, "$.largeUrl")).isEqualTo("/photos/" + photo.largeFile());
		return photo;
	}

	private HttpResponse<String> sendPhoto(String session, byte[] content) throws Exception {
		var body = new ByteArrayOutputStream();
		body.writeBytes("--x\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.jpg\"\r\n\r\n"
				.getBytes(StandardCharsets.UTF_8));
		body.writeBytes(content);
		body.writeBytes("\r\n--x--\r\n".getBytes(StandardCharsets.UTF_8));
		return send("/api/admin/photos", "XSRF-TOKEN=t; " + session, "multipart/form-data; boundary=x", body.toByteArray());
	}

	private HttpResponse<String> send(String address, String cookies, String type, byte[] body) throws Exception {
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + address))
				.header("Cookie", cookies).header("X-XSRF-TOKEN", "t").header("Content-Type", type)
				.POST(BodyPublishers.ofByteArray(body)).build();
		try (HttpClient client = HttpClient.newHttpClient()) {
			return client.send(request, BodyHandlers.ofString());
		}
	}

	private Path file(String name) {
		return properties.directory().resolve(name);
	}

	/** 60 by 40 pixels, red on the left and blue on the right. */
	private static byte[] sample(String format) throws IOException {
		if (format.equals("webp")) {
			// Java cannot write WebP, so this file was made with a browser.
			return PhotoUploadTest.class.getResourceAsStream("/photos/red-blue.webp").readAllBytes();
		}
		return encode(redAndBlue(60, 40), format);
	}

	private static BufferedImage redAndBlue(int width, int height) {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
		Graphics2D graphics = image.createGraphics();
		graphics.setColor(Color.RED);
		graphics.fillRect(0, 0, width / 2, height);
		graphics.setColor(Color.BLUE);
		graphics.fillRect(width / 2, 0, width - width / 2, height);
		graphics.dispose();
		return image;
	}

	private static byte[] encode(BufferedImage image, String format) throws IOException {
		var output = new ByteArrayOutputStream();
		assertThat(ImageIO.write(image, format, output)).isTrue();
		return output.toByteArray();
	}

	/** Adds what a camera would: "turn this photo to the right", and a location. */
	private static byte[] withDetails(byte[] jpeg) {
		ByteBuffer details = ByteBuffer.allocate(66);
		details.putShort((short) 0xFFE1).putShort((short) 64).put("Exif\0\0".getBytes(StandardCharsets.US_ASCII));
		details.put("MM".getBytes(StandardCharsets.US_ASCII)).putShort((short) 42).putInt(8);
		details.putShort((short) 2);
		details.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) 6).putShort((short) 0);
		details.putShort((short) 0x8825).putShort((short) 4).putInt(1).putInt(38);
		details.putInt(0);
		details.putShort((short) 1);
		details.putShort((short) 1).putShort((short) 2).putInt(2).put((byte) 'N').put(new byte[3]);
		details.putInt(0);
		return ByteBuffer.allocate(jpeg.length + details.capacity())
				.put(jpeg, 0, 2).put(details.array()).put(jpeg, 2, jpeg.length - 2).array();
	}

	private static void expectColor(BufferedImage image, int x, int y, Color expected) {
		Color actual = new Color(image.getRGB(x, y));
		assertThat(Math.abs(actual.getRed() - expected.getRed())).as("red").isLessThan(20);
		assertThat(Math.abs(actual.getGreen() - expected.getGreen())).as("green").isLessThan(20);
		assertThat(Math.abs(actual.getBlue() - expected.getBlue())).as("blue").isLessThan(20);
	}
}
