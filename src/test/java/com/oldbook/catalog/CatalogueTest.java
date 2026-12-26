package com.oldbook.catalog;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

import com.oldbook.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

@IntegrationTest
class CatalogueTest {

	@Autowired
	MockMvcTester mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	JsonMapper json;

	@Value("${photos.dir}")
	Path photos;

	@BeforeEach
	void emptyCatalogue() {
		jdbc.update("delete from book");
	}

	// OBS-10

	@Test
	void listsTheFixedCategoriesInOrder() {
		assertThat(mvc.get().uri("/api/categories")).hasStatusOk().bodyJson()
				.extractingPath("$[*].name").asArray().hasSize(10).startsWith("Văn học Việt Nam", "Văn học nước ngoài")
				.endsWith("Khác");
	}

	// OBS-11

	@Test
	void draftNeedsOnlyATitleAndCanBeCompletedLater() {
		JsonNode draft = body(send("POST", "/api/admin/books", Map.of("title", "  Số đỏ ")));
		assertThat(draft.get("title").asString()).isEqualTo("Số đỏ");
		assertThat(draft.get("status").asString()).isEqualTo("DRAFT");
		assertThat(draft.get("reference").asString()).matches("OB-\\d{6}");

		var complete = complete("Số đỏ");
		complete.put("version", draft.get("version").asInt());
		complete.put("isbn", "978-604-1-00001-2");
		JsonNode saved = body(send("PUT", "/api/admin/books/" + id(draft), complete));
		assertThat(saved.get("isbn").asString()).isEqualTo("9786041000012");
		assertThat(saved.get("priceVnd").asLong()).isEqualTo(50_000);
	}

	@Test
	void wrongValuesAreRefusedOnTheirField() {
		refused(Map.of("title", " "), "title");
		refused(Map.of("title", "A", "priceVnd", 0), "priceVnd");
		refused(Map.of("title", "A", "priceVnd", 10.5), "priceVnd");
		refused(Map.of("title", "A", "priceVnd", "nhiều"), "priceVnd");
		refused(Map.of("title", "A", "description", "x".repeat(5001)), "description");
		refused(Map.of("title", "A", "isbn", "12"), "isbn");
		refused(Map.of("title", "A", "categoryId", 999), "categoryId");
		assertThat(jdbc.queryForObject("select count(*) from book", Integer.class)).isZero();
	}

	@Test
	void referencesAreNeverReused() {
		JsonNode first = body(send("POST", "/api/admin/books", Map.of("title", "A")));
		assertThat(send("DELETE", "/api/admin/books/" + id(first), null)).hasStatus(204);
		JsonNode second = body(send("POST", "/api/admin/books", Map.of("title", "B")));
		assertThat(id(second)).isGreaterThan(id(first));
	}

	@Test
	void theLaterOfTwoTabsIsRefused() {
		JsonNode book = body(send("POST", "/api/admin/books", Map.of("title", "A")));
		var edit = Map.<String, Object>of("title", "B", "version", book.get("version").asInt());
		assertThat(send("PUT", "/api/admin/books/" + id(book), edit)).hasStatusOk();
		assertThat(send("PUT", "/api/admin/books/" + id(book), edit)).hasStatus(409)
				.bodyJson().extractingPath("$.detail").asString().contains("tải lại");
	}

	@Test
	void hostileTextIsStoredAsPlainText() {
		var input = complete("<script>alert(1)</script>'; drop table book; --");
		long id = publish(input);
		assertThat(mvc.get().uri("/api/books/" + id)).hasStatusOk().bodyJson().extractingPath("$.title")
				.isEqualTo(input.get("title"));
	}

	// OBS-12

	@Test
	void coverIsReencodedUprightAndReplacedFilesGo() throws Exception {
		long id = id(body(send("POST", "/api/admin/books", Map.of("title", "A"))));
		byte[] sideways = withExif(image("jpeg", 1600, 800), 6);
		assertThat(new String(sideways, StandardCharsets.ISO_8859_1)).contains("GPS-SECRET");

		String first = body(upload(id, sideways)).get("cover").asString();
		byte[] stored = Files.readAllBytes(photos.resolve(first));
		BufferedImage result = ImageIO.read(new java.io.ByteArrayInputStream(stored));
		assertThat(result.getHeight()).isEqualTo(900);
		assertThat(result.getWidth()).isEqualTo(450);
		// The left (red) half of the raw picture is the top once it is upright.
		assertThat(new Color(result.getRGB(225, 100)).getRed()).isGreaterThan(200);
		assertThat(new Color(result.getRGB(225, 800)).getBlue()).isGreaterThan(200);
		assertThat(new String(stored, StandardCharsets.ISO_8859_1)).doesNotContain("Exif", "GPS-SECRET");
		assertThat(mvc.get().uri("/photos/" + first)).hasStatusOk().hasContentType(MediaType.IMAGE_JPEG);

		String second = body(upload(id, image("png", 300, 400))).get("cover").asString();
		assertThat(photos.resolve(first)).doesNotExist();
		assertThat(photos.resolve(second)).exists();
		assertThat(body(send("DELETE", "/api/admin/books/" + id + "/cover", null)).get("cover").isNull()).isTrue();
		assertThat(photos.resolve(second)).doesNotExist();
	}

	@Test
	void otherFilesAreRefusedWithAReason() throws Exception {
		long id = id(body(send("POST", "/api/admin/books", Map.of("title", "A"))));
		byte[] png = image("png", 50, 50);
		for (byte[] bad : List.of("<html>not an image</html>".getBytes(), image("gif", 50, 50), new byte[0],
				java.util.Arrays.copyOf(png, 60))) {
			assertThat(upload(id, bad)).hasStatus(400).bodyJson().extractingPath("$.errors[0].field").isEqualTo("file");
		}
		assertThat(mvc.get().uri("/api/admin/books/" + id).with(user("admin"))).bodyJson()
				.extractingPath("$.cover").isNull();
	}

	// OBS-13

	@Test
	void publishingNamesWhatIsMissing() {
		long id = id(body(send("POST", "/api/admin/books", Map.of("title", "A"))));
		assertThat(status(id, "AVAILABLE")).hasStatus(400).bodyJson().extractingPath("$.errors[*].field").asArray()
				.containsExactly("author", "priceVnd", "categoryId");
		assertThat(mvc.get().uri("/api/books/" + id)).hasStatus(404);
	}

	@Test
	void soldCanBeReversedAndTheListingDateStays() {
		long id = publish(complete("A"));
		var listed = jdbc.queryForObject("select listed_at from book where id = ?", java.sql.Timestamp.class, id);
		assertThat(status(id, "SOLD")).hasStatusOk();
		assertThat(titles("/api/books")).isEmpty();
		assertThat(status(id, "DRAFT")).hasStatusOk();
		assertThat(status(id, "AVAILABLE")).hasStatusOk();
		assertThat(titles("/api/books")).containsExactly("A");
		assertThat(jdbc.queryForObject("select listed_at from book where id = ?", java.sql.Timestamp.class, id))
				.isEqualTo(listed);
	}

	@Test
	void aPublishedBookCannotLoseARequiredField() {
		long id = publish(complete("A"));
		JsonNode book = body(mvc.get().uri("/api/admin/books/" + id).with(user("admin")).exchange());
		assertThat(send("PUT", "/api/admin/books/" + id, Map.of("title", "A", "version", book.get("version").asInt())))
				.hasStatus(400);
	}

	// OBS-14

	@Test
	void administratorFindsAnyBookByTextReferenceAndState() {
		long draft = id(body(send("POST", "/api/admin/books", Map.of("title", "Đất rừng phương Nam"))));
		long sold = publish(complete("Tắt đèn"));
		status(sold, "SOLD");
		publish(complete("Chí Phèo"));

		assertThat(titles("/api/admin/books")).hasSize(3);
		assertThat(titles("/api/admin/books?q=dat rung")).containsExactly("Đất rừng phương Nam");
		assertThat(titles("/api/admin/books?q=" + "ob-%06d".formatted(sold))).containsExactly("Tắt đèn");
		assertThat(titles("/api/admin/books?status=DRAFT")).containsExactly("Đất rừng phương Nam");
		assertThat(titles("/api/admin/books?status=AVAILABLE")).containsExactly("Chí Phèo");
		assertThat(titles("/api/admin/books?status=SOLD")).containsExactly("Tắt đèn");
		assertThat(draft).isPositive();
	}

	// OBS-15

	@Test
	void deletingRemovesTheRecordAndTheCoverInAnyState() throws Exception {
		for (String state : List.of("DRAFT", "AVAILABLE", "SOLD")) {
			long id = id(body(send("POST", "/api/admin/books", complete("A"))));
			String cover = body(upload(id, image("jpeg", 60, 90))).get("cover").asString();
			status(id, state);
			assertThat(send("DELETE", "/api/admin/books/" + id, null)).hasStatus(204);
			assertThat(photos.resolve(cover)).doesNotExist();
			assertThat(mvc.get().uri("/api/books/" + id)).hasStatus(404);
			assertThat(mvc.get().uri("/api/admin/books/" + id).with(user("admin"))).hasStatus(404);
		}
	}

	// OBS-16

	@Test
	void showsNewestAvailableBooksTwentyFourAtATime() {
		for (int i = 1; i <= 25; i++) {
			publish(complete("Sách " + i));
		}
		assertThat(titles("/api/books")).hasSize(24).startsWith("Sách 25", "Sách 24");
		assertThat(titles("/api/books?page=2")).containsExactly("Sách 1");
		assertThat(titles("/api/books?page=-5")).hasSize(24);
	}

	// OBS-17

	@Test
	void searchIgnoresAccentsAndCombinesWithCategoryAndPriceOrder() {
		var first = complete("Đất rừng phương Nam");
		first.put("author", "Đoàn Giỏi");
		first.put("isbn", "9786042000017");
		publish(first);
		var second = complete("Mắt biếc");
		second.put("author", "Nguyễn Nhật Ánh");
		second.put("priceVnd", 90_000);
		second.put("categoryId", 3);
		publish(second);

		assertThat(titles("/api/books?q=nguyen")).containsExactly("Mắt biếc");
		assertThat(titles("/api/books?q=dat")).containsExactly("Đất rừng phương Nam");
		assertThat(titles("/api/books?q=ĐẤT giỏi")).containsExactly("Đất rừng phương Nam");
		assertThat(titles("/api/books?q=978-604-2-00001-7")).containsExactly("Đất rừng phương Nam");
		assertThat(titles("/api/books?q=9786042000017")).containsExactly("Đất rừng phương Nam");
		assertThat(titles("/api/books?q=mat&category=thieu-nhi")).containsExactly("Mắt biếc");
		assertThat(titles("/api/books?q=mat&category=khac")).isEmpty();
		assertThat(titles("/api/books?sort=price-asc")).containsExactly("Đất rừng phương Nam", "Mắt biếc");
		assertThat(titles("/api/books?sort=price-desc")).containsExactly("Mắt biếc", "Đất rừng phương Nam");
		for (String odd : List.of("%", "_", "\\", "' or 1=1 --", "\u0000", "😀")) {
			assertThat(titles("/api/books?q=" + odd)).as(odd).isEmpty();
		}
	}

	// OBS-18

	@Test
	void soldBookKeepsItsPageAndDraftHasNone() {
		long id = publish(complete("A"));
		status(id, "SOLD");
		assertThat(mvc.get().uri("/api/books/" + id)).hasStatusOk().bodyJson().extractingPath("$.status").isEqualTo("SOLD");
		status(id, "DRAFT");
		assertThat(mvc.get().uri("/api/books/" + id)).hasStatus(404);
		assertThat(mvc.get().uri("/api/books/abc")).hasStatus(400);
	}

	private static Map<String, Object> complete(String title) {
		return new HashMap<>(Map.of("title", title, "author", "Tác giả", "priceVnd", 50_000, "categoryId", 1));
	}

	private long publish(Map<String, Object> input) {
		long id = id(body(send("POST", "/api/admin/books", input)));
		assertThat(status(id, "AVAILABLE")).hasStatusOk();
		return id;
	}

	private MvcTestResult status(long id, String status) {
		return send("PUT", "/api/admin/books/" + id + "/status", Map.of("status", status));
	}

	private void refused(Map<String, Object> input, String field) {
		assertThat(send("POST", "/api/admin/books", input)).hasStatus(400)
				.bodyJson().extractingPath("$.errors[0].field").isEqualTo(field);
	}

	private MvcTestResult send(String method, String uri, Map<String, Object> input) {
		var request = mvc.method(org.springframework.http.HttpMethod.valueOf(method)).uri(uri).with(user("admin")).with(csrf());
		if (input != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(input));
		}
		return request.exchange();
	}

	private MvcTestResult upload(long id, byte[] file) {
		return mvc.perform(MockMvcRequestBuilders
				.multipart(org.springframework.http.HttpMethod.PUT, "/api/admin/books/" + id + "/cover")
				.file(new MockMultipartFile("file", "anh.jpg", "image/jpeg", file)).with(user("admin")).with(csrf()));
	}

	private List<String> titles(String uri) {
		String[] parts = uri.split("\\?", 2);
		var request = mvc.get().uri(parts[0]).with(user("admin"));
		if (parts.length > 1) {
			for (String pair : parts[1].split("&")) {
				request.param(pair.split("=", 2)[0], pair.split("=", 2)[1]);
			}
		}
		return body(request.exchange()).get("items").valueStream().map(item -> item.get("title").asString()).toList();
	}

	private JsonNode body(MvcTestResult result) {
		assertThat(result).hasStatus2xxSuccessful();
		return json.readTree(result.getResponse().getContentAsByteArray());
	}

	private static long id(JsonNode book) {
		return book.get("id").asLong();
	}

	/** Left half red, right half blue. */
	private static byte[] image(String format, int width, int height) throws Exception {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		var graphics = image.createGraphics();
		graphics.setColor(Color.RED);
		graphics.fillRect(0, 0, width / 2, height);
		graphics.setColor(Color.BLUE);
		graphics.fillRect(width / 2, 0, width, height);
		var out = new ByteArrayOutputStream();
		ImageIO.write(image, format, out);
		return out.toByteArray();
	}

	/** Adds an Exif block with an orientation and some "location" text after the JPEG start marker. */
	private static byte[] withExif(byte[] jpeg, int orientation) throws Exception {
		var tiff = new ByteArrayOutputStream();
		tiff.write(new byte[] {'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0});
		tiff.write("GPS-SECRET".getBytes());
		var out = new ByteArrayOutputStream();
		out.write(jpeg, 0, 2);
		int length = 2 + 6 + tiff.size();
		out.write(new byte[] {(byte) 0xFF, (byte) 0xE1, (byte) (length >> 8), (byte) length, 'E', 'x', 'i', 'f', 0, 0});
		out.write(tiff.toByteArray());
		out.write(jpeg, 2, jpeg.length - 2);
		return out.toByteArray();
	}
}
