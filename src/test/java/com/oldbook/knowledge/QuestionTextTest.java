package com.oldbook.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import com.oldbook.knowledge.QuestionText.Extreme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class QuestionTextTest {

	private static final int NO_LIMIT = Integer.MAX_VALUE;

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			Sách lịch sử dưới 60.000đ            | 0      | 59999
			sach lich su duoi 60k                | 0      | 59999
			Sách dưới 100 nghìn đồng             | 0      | 99999
			Có cuốn nào dưới giá 60,000 VND?     | 0      | 59999
			Không quá 1,5 triệu                  | 0      | 1500000
			Tối đa 50 ngàn thôi                  | 0      | 50000
			Rẻ hơn 50k                           | 0      | 49999
			50k trở xuống                        | 0      | 50000
			Tới 80000 là được                    | 0      | 80000
			Trên 100k                            | 100001 | 2147483647
			Cuốn nào đắt hơn 200.000 ₫           | 200001 | 2147483647
			Từ 100k trở lên                      | 100000 | 2147483647
			Không dưới 1tr                       | 1000000 | 2147483647
			Truyện từ 50k đến 100k               | 50000  | 100000
			Truyện từ 50 đến 100k                | 50000  | 100000
			Truyện 50k-100k                      | 50000  | 100000
			Truyện 50.000đ – 100.000đ            | 50000  | 100000
			Trên 50k và dưới 100k                | 50001  | 99999
			""")
	void readsPriceLimits(String question, int min, int max) {
		QuestionText wish = QuestionText.of(question);
		assertThat(wish.minPrice()).isEqualTo(min);
		assertThat(wish.maxPrice()).isEqualTo(max);
	}

	@ParameterizedTest
	@ValueSource(strings = { "Sách cho bé dưới 10 tuổi", "Việt Nam từ 1945 đến 1975", "Sách in từ năm 2000 đến 2010",
			"Cuốn nào trên 300 trang?", "Sách trên 300 tr", "Số đỏ giá 60k phải không?", "Từ 100k đến 50k",
			"Dưới 99999999999999999999", "Trên bìa có số 60000000000" })
	void doesNotTakeOtherNumbersForLimits(String question) {
		QuestionText wish = QuestionText.of(question);
		assertThat(wish.minPrice()).isZero();
		assertThat(wish.maxPrice()).isEqualTo(NO_LIMIT);
	}

	@ParameterizedTest
	@CsvSource({ "Cuốn nào rẻ nhất?,CHEAPEST", "sach re nhat,CHEAPEST", "Giá thấp nhất là bao nhiêu,CHEAPEST",
			"Sách đắt nhất,MOST_EXPENSIVE", "Cuốn mắc nhất,MOST_EXPENSIVE", "Giá cao nhất,MOST_EXPENSIVE",
			"Cuốn hay nhất,", "Có cuốn nào rẻ hơn không?,", "Quốc gia re nhatrang," })
	void readsCheapestAndMostExpensive(String question, Extreme extreme) {
		assertThat(QuestionText.of(question).extreme()).isEqualTo(extreme);
	}

	@Test
	void keepsOnlyWordsThatSaySomethingAboutABook() {
		assertThat(QuestionText.of("Shop có sách lịch sử, lịch sử Việt Nam dưới 60.000đ không ạ?").words())
				.containsExactly("lich", "su", "viet", "nam");
		assertThat(QuestionText.of("Sách khoa học rẻ nhất").words()).containsExactly("khoa", "hoc");
		assertThat(QuestionText.of("Còn cuốn nào không?").words()).isEmpty();
		assertThat(QuestionText.of("?!").words()).isEmpty();
		assertThat(QuestionText.of("Có cuốn nào khác rẻ hơn không?").words()).isEmpty();
		assertThat(QuestionText.of("Đất đai và hôn nhân").words()).containsExactly("dat", "dai", "hon", "nhan");
	}

	@Test
	void findsNeighbours() {
		assertThat(QuestionText.of("Có truyện thiếu nhi, truyện dân gian không?").pairs())
				.extracting(pair -> pair.first() + " " + pair.second())
				.containsExactly("truyen thieu", "thieu nhi", "nhi truyen", "truyen dan", "dan gian");
		// Not "su viet", because a price was between them.
		assertThat(QuestionText.of("Lịch sử dưới 60k Việt Nam").pairs())
				.extracting(pair -> pair.first() + " " + pair.second()).containsExactly("lich su", "viet nam");
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			Tiệm có Số đỏ không            | Số đỏ
			so do con ko                   | Số đỏ
			SỐ ĐỎ                          | Số đỏ
			Shop có cuốn so do không ạ     | Số đỏ
			Cho mình cuốn "Hoà bình"       | Hòa bình
			toi tai gioi ban cung the      | Tôi tài giỏi, bạn cũng thế!
			""")
	void findsCompleteNames(String question, String name) {
		assertThat(QuestionText.contains(question, name)).isTrue();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			Có sách về sơ đồ không         | Số đỏ
			Tiệm có cuốn Số không          | Số đỏ
			Có sách về số đỏng không       | Số đỏ
			Số                             | Số đỏ
			Có gì hay                      | !!!
			""")
	void refusesOtherNames(String question, String name) {
		assertThat(QuestionText.contains(question, name)).isFalse();
	}

	/** Accents that come as separate characters, as some keyboards send them. */
	@Test
	void understandsSeparateAccents() {
		String question = java.text.Normalizer.normalize("Tiệm có Số đỏ dưới 60k", java.text.Normalizer.Form.NFD);
		assertThat(QuestionText.contains(question, "Số đỏ")).isTrue();
		assertThat(QuestionText.contains(question, "Sơ đồ")).isFalse();
		assertThat(QuestionText.of(question).maxPrice()).isEqualTo(59_999);
	}
}
