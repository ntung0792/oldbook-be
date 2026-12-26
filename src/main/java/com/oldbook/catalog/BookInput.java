package com.oldbook.catalog;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** The book form. Blank text counts as empty. {@code version} is the one the editor started from. */
public record BookInput(
		@NotBlank(message = "Vui lòng nhập tên sách.")
		@Size(max = 300, message = "Tên sách dài tối đa 300 ký tự.") String title,
		@Size(max = 200, message = "Tác giả dài tối đa 200 ký tự.") String author,
		@Min(value = 1, message = "Giá phải là số nguyên lớn hơn 0.")
		@Max(value = 1_000_000_000, message = "Giá tối đa là 1.000.000.000 ₫.") Long priceVnd,
		Long categoryId,
		@Size(max = 5000, message = "Mô tả dài tối đa 5.000 ký tự.") String description,
		@Size(max = 200, message = "Nhà xuất bản dài tối đa 200 ký tự.") String publisher,
		@Min(value = 1000, message = "Năm xuất bản không hợp lệ.")
		@Max(value = 2100, message = "Năm xuất bản không hợp lệ.") Integer publicationYear,
		@Size(max = 50, message = "Ngôn ngữ dài tối đa 50 ký tự.") String language,
		@Pattern(regexp = "\\d{9}[\\dX]|\\d{13}", message = "ISBN phải có 10 hoặc 13 chữ số.") String isbn,
		Integer version) {

	public BookInput {
		title = clean(title);
		author = clean(author);
		description = clean(description);
		publisher = clean(publisher);
		language = clean(language);
		isbn = isbn == null ? null : clean(isbn.replaceAll("[\\s-]", "").toUpperCase());
	}

	private static String clean(String text) {
		String cleaned = text == null ? "" : text.replace("\0", "").strip();
		return cleaned.isEmpty() ? null : cleaned;
	}
}
