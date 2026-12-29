package com.oldbook.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.oldbook.catalog.BookCondition;
import com.oldbook.catalog.BookForSale;
import org.junit.jupiter.api.Test;

class BookChooserTest {

	@Test
	void keepsAllOfUpToAHundredBooks() {
		List<BookForSale> books = others(100);
		assertThat(BookChooser.choose(books, Set.of(), List.of("gì cũng được"))).isEqualTo(books);
	}

	@Test
	void findsWordsWithoutAccentsAndFillsUpWithTheNewestBooks() {
		List<BookForSale> books = others(300);
		books.add(book(1, "Mắt biếc", "Nguyễn Nhật Ánh", null));
		List<BookForSale> chosen = BookChooser.choose(books, Set.of(), List.of("co sach mat biec ko?"));
		assertThat(chosen).hasSize(100);
		assertThat(chosen).extracting(BookForSale::id).startsWith(1L, 1299L, 1298L);
	}

	@Test
	void prefersShownBooksThenTitlesThenNeighbouringWords() {
		List<BookForSale> books = others(300);
		books.add(book(5, "Chuyện khác", "Ai đó", "Kể về lịch sử nước ta"));
		books.add(book(4, "Chuyện khác", "Ai đó", "Lịch treo tường và sử dụng"));
		books.add(book(3, "Lịch sử Việt Nam", "Ai đó", null));
		books.add(book(2, "Đã giới thiệu", "Ai đó", null));
		assertThat(BookChooser.choose(books, Set.of(2L), List.of("Cuốn nào rẻ hơn?", "Sách lịch sử")))
				.extracting(BookForSale::id).startsWith(2L, 3L, 5L, 4L);
	}

	@Test
	void ignoresWordsThatEveryQuestionContains() {
		List<BookForSale> books = others(300);
		books.add(book(1, "Có sách nào cho bạn không", "Ai đó", null));
		assertThat(BookChooser.choose(books, Set.of(), List.of("Có sách nào cho mình không?")))
				.isEqualTo(books.subList(0, 100));
	}

	@Test
	void findsWholeWordsOnly() {
		List<BookForSale> books = others(300);
		books.add(book(1, "Hoang dã", "Ai đó", null));
		assertThat(BookChooser.choose(books, Set.of(), List.of("ho"))).isEqualTo(books.subList(0, 100));
	}

	private static List<BookForSale> others(int count) {
		List<BookForSale> books = new ArrayList<>();
		for (int i = count - 1; i >= 0; i--) {
			books.add(book(1000 + i, "Tựa " + i, "Tác giả", null));
		}
		return books;
	}

	private static BookForSale book(long id, String title, String author, String description) {
		return new BookForSale(id, title, author, "Danh mục", BookCondition.GOOD, null, 50000, 1, null, null, description);
	}
}
