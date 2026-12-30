package com.oldbook.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** How books and policies become the texts that the chatbot searches. */
class PassagesTest {

	private static final String POLICIES = """
			A. Chính sách vận chuyển
			1. Phí giao hàng
			Phí là 30.000đ cho mỗi đơn hàng.
			- Miễn phí từ 500.000đ
			- Giao toàn quốc
			II. Hiệu lực
			Áp dụng từ ngày 01/01/2027.

			B. Chính sách đổi trả
			Khách được trả sách trong 3 ngày.
			""";

	// Books

	@Test
	void writesABookLikeThis() {
		Passage passage = book("Chuyến phiêu lưu của chú Dế Mèn.").passages().getFirst();
		assertThat(passage.content()).isEqualTo("""
				Dế Mèn phiêu lưu ký
				Tác giả: Tô Hoài
				Danh mục: Thiếu nhi
				Nhà xuất bản: Kim Đồng
				Năm xuất bản: 2019
				Chuyến phiêu lưu của chú Dế Mèn.""");
		assertThat(passage.mainText()).isEqualTo("Dế Mèn phiêu lưu ký\nTô Hoài");
		assertThat(passage.otherText()).isEqualTo("Thiếu nhi\nKim Đồng\n2019\nChuyến phiêu lưu của chú Dế Mèn.");
	}

	@Test
	void leavesOutWhatIsMissing() {
		assertThat(new BookText(1, "Số đỏ", "Vũ Trọng Phụng", "Văn học", null, null, null).passages())
				.singleElement().extracting(Passage::content)
				.isEqualTo("Số đỏ\nTác giả: Vũ Trọng Phụng\nDanh mục: Văn học");
	}

	@Test
	void splitsOnlyLongDescriptions() {
		String sentence = "Một câu về cuốn sách này, dài năm mươi ký tự đó. ";
		assertThat(book("a".repeat(1_500)).passages()).hasSize(1);
		String description = sentence.repeat(100).strip();

		List<Passage> passages = book(description).passages();

		assertThat(passages).hasSizeGreaterThan(3).allSatisfy(passage -> {
			assertThat(passage.content()).startsWith("Dế Mèn phiêu lưu ký\nTác giả: Tô Hoài\nDanh mục: Thiếu nhi\n")
					.endsWith("đó.");
			assertThat(passage.content().length()).isLessThan(1_700);
		});
		String all = String.join(" ", passages.stream()
				.map(passage -> passage.content().substring(passage.content().indexOf("2019\n") + 5)).toList());
		assertThat(all).isEqualTo(description);
	}

	// Policies

	@Test
	void splitsPoliciesAtTheirHeadings() {
		assertThat(contents(POLICIES)).containsExactly(
				"""
				A. Chính sách vận chuyển
				1. Phí giao hàng
				Phí là 30.000đ cho mỗi đơn hàng.
				- Miễn phí từ 500.000đ
				- Giao toàn quốc""",
				"""
				A. Chính sách vận chuyển
				1. Phí giao hàng
				II. Hiệu lực
				Áp dụng từ ngày 01/01/2027.""",
				"""
				B. Chính sách đổi trả
				Khách được trả sách trong 3 ngày.""");
		assertThat(PolicyText.passages(POLICIES).getLast().mainText()).isEqualTo("B. Chính sách đổi trả");
	}

	@Test
	void understandsHeadingsWithoutNumbers() {
		assertThat(contents("Giao hàng\r\nTrong 3 ngày.\r\n\r\nĐổi trả\r\nTrong 7 ngày."))
				.containsExactly("Giao hàng\nTrong 3 ngày.", "Đổi trả\nTrong 7 ngày.");
	}

	@Test
	void keepsNumberedListsTogether() {
		assertThat(contents("B. Không nhận trả\n1. Sách ướt\n2. Sách rách\n3. Sách đã viết\nC. Liên hệ\nGọi cho tiệm."))
				.containsExactly("B. Không nhận trả\n1. Sách ướt\n2. Sách rách\n3. Sách đã viết",
						"C. Liên hệ\nGọi cho tiệm.");
	}

	@Test
	void keepsHeadingsWithoutText() {
		assertThat(contents("A. Miễn phí giao từ 500.000đ\n\nB. Đổi trả\nTrong 7 ngày.\n\nC. Không bán sỉ"))
				.containsExactly("A. Miễn phí giao từ 500.000đ", "B. Đổi trả\nTrong 7 ngày.", "C. Không bán sỉ");
	}

	@Test
	void repeatsTheHeadingOfALongTopic() {
		List<String> contents = contents("B. Đổi trả\n" + "Khách được trả sách trong bảy ngày. ".repeat(60));
		assertThat(contents).hasSizeGreaterThan(2).allSatisfy(content -> assertThat(content)
				.startsWith("B. Đổi trả\nKhách").endsWith("ngày.").hasSizeLessThanOrEqualTo(1_000));
	}

	@ParameterizedTest
	@ValueSource(strings = { "", " \n\t\n " })
	void makesNothingFromNothing(String policies) {
		assertThat(PolicyText.passages(policies)).isEmpty();
		assertThat(PolicyText.passages(null)).isEmpty();
	}

	/** Builds many texts from lines that are hard to tell apart. The seed is fixed, so a failure can be repeated. */
	@Test
	void neverLosesAWordOrExceedsTheLimit() {
		String[] pieces = { "A. Giao hàng", "B. Đổi trả", "I. Phí", "II. Hiệu lực", "1. Thời gian", "2) Điều kiện",
				"1.1. Ngoại thành", "1.2.3. Khác", "- Miễn phí", "", "", "Liên hệ", "Lưu ý:",
				"Khách được trả sách trong 3 ngày. Sau đó thì không!", "Câu dài không dấu chấm ".repeat(60),
				"x".repeat(2_300), "😀".repeat(700), "H".repeat(100), "Xem thêm. ".repeat(130) };
		Random random = new Random(143);
		for (int i = 0; i < 5_000; i++) {
			String policies = String.join("\n",
					random.ints(random.nextInt(1, 12), 0, pieces.length).mapToObj(p -> pieces[p]).toList());
			List<Passage> passages = PolicyText.passages(policies);

			assertThat(passages).allSatisfy(passage -> assertThat(passage.content()).hasSizeLessThanOrEqualTo(1_000));
			// Without repeated headings, exactly the original text is left, in the same order.
			StringBuilder found = new StringBuilder();
			List<String> open = List.of();
			for (Passage passage : passages) {
				List<String> titles = passage.mainText().isEmpty() ? List.of() : passage.mainText().lines().toList();
				int same = 0;
				while (same < Math.min(open.size(), titles.size()) && open.get(same).equals(titles.get(same))) {
					same++;
				}
				titles.subList(same, titles.size()).forEach(found::append);
				found.append(passage.otherText());
				open = titles;
			}
			assertContainsInOrder(found.toString().replaceAll("\\s", ""), policies);
		}
	}

	/** Two equal headings in a row look like a repeated one here, so only missing headings are tolerated. */
	private static void assertContainsInOrder(String found, String policies) {
		int position = 0;
		for (String line : policies.lines().toList()) {
			String text = line.replaceAll("\\s", "");
			if (found.startsWith(text, position)) {
				position += text.length();
			}
			else {
				assertThat(found.substring(0, position)).as("%s in%n%s", line, policies).contains(text);
			}
		}
		assertThat(position).as(policies).isEqualTo(found.length());
	}

	// Words and hash

	@Test
	void findsWordsBetweenAnySigns() {
		assertThat(Passage.words("Đổi/trả: 60.000đ, a-b\u00a0(Tô Hoài)")).isEqualTo("doi tra 60 000d a b to hoai");
	}

	@Test
	void changesTheHashWithTheText() {
		assertThat(book("a").passages().getFirst().hash()).hasSize(64)
				.isEqualTo(book("a").passages().getFirst().hash())
				.isNotEqualTo(book("b").passages().getFirst().hash());
	}

	private static BookText book(String description) {
		return new BookText(1, "Dế Mèn phiêu lưu ký", "Tô Hoài", "Thiếu nhi", "Kim Đồng", 2019, description);
	}

	private static List<String> contents(String policies) {
		return PolicyText.passages(policies).stream().map(Passage::content).toList();
	}
}
