package com.oldbook.chat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;

import com.oldbook.catalog.BookForSale;
import com.oldbook.store.PaymentMethod;
import com.oldbook.store.StoreSettings;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Everything the AI knows: its rules, how the store works, the published policies and the books. The parts that change
 * least come first, because the AI service charges less for a beginning that it has read a moment ago.
 */
@Component
class ChatContext {

	/** What customers often ask, and the words that show that the policies say something about it. */
	private enum Topic {
		RETURNS("Đổi trả", "doi tra|doi hang|doi sach|tra hang|tra sach|tra lai|hoan tien"),
		DELIVERY("Thời gian và khu vực giao hàng", "giao hang|giao sach|giao toan quoc|van chuyen|ship"),
		PROBLEMS("Sách giao sai hoặc bị hỏng", "hong|rach|loi|giao sai|sach sai|giao nham");

		private final String label;
		private final String words;

		Topic(String label, String words) {
			this.label = label;
			this.words = words;
		}

		boolean isIn(String policies) {
			return BookChooser.words(policies).matches("(.* )?(" + words + ")( .*)?");
		}
	}

	private final String instructions;

	ChatContext() {
		try {
			instructions = new ClassPathResource("chat/instructions.txt").getContentAsString(StandardCharsets.UTF_8);
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** @param available how many books are for sale. More than the list means that the list is not complete. */
	String build(StoreSettings store, List<BookForSale> books, int available) {
		StringJoiner text = new StringJoiner("\n").add(instructions);
		text.add("# Thông tin tiệm");
		add(text, "Tên", store.name());
		add(text, "Địa chỉ", store.address());
		add(text, "Điện thoại và Zalo", store.phone());
		add(text, "Email", store.email());
		if (store.isCheckoutOpen()) {
			add(text, "Phí giao hàng mỗi đơn", store.deliveryFee() == 0 ? "miễn phí" : price(store.deliveryFee()));
			add(text, "Cách thanh toán", store.paymentMethods().contains(PaymentMethod.BANK_TRANSFER)
					? "tiền mặt khi nhận hàng, hoặc chuyển khoản" : "tiền mặt khi nhận hàng");
		}
		else {
			text.add("- Hiện tiệm chưa nhận đơn trên trang web. Khách liên hệ tiệm để mua.");
		}

		text.add("").add("# Chính sách của tiệm");
		if (store.policies() != null) {
			text.add("<chinh_sach>").add(store.policies()).add("</chinh_sach>");
		}
		for (Topic topic : Topic.values()) {
			if (store.policies() == null || !topic.isIn(store.policies())) {
				add(text, topic.label, "chưa công bố");
			}
		}
		text.add("- Điều gì không có ở đây thì tiệm chưa công bố. Khi đó hãy trả lời theo mẫu: \"Tiệm chưa công bố thông"
				+ " tin về ... Bạn gọi hoặc nhắn Zalo cho tiệm theo số điện thoại bên dưới nhé.\"");

		text.add("").add("# Sách đang bán");
		if (books.isEmpty()) {
			text.add("Hiện tiệm không có cuốn nào đang bán.");
		}
		else if (books.size() < available) {
			text.add(("Danh sách này chỉ có %d trong %d cuốn đang bán. Nếu không thấy cuốn khách cần, đừng nói là tiệm không"
					+ " có. Hãy nói là bạn chưa thấy, và mời khách tìm trên trang chủ.").formatted(books.size(), available));
		}
		else {
			text.add("Đây là toàn bộ sách đang bán.");
		}
		books.forEach(book -> text.add(line(book)));
		return text.toString();
	}

	private static String line(BookForSale book) {
		StringJoiner line = new StringJoiner(" | ", "- ", "");
		line.add("id " + book.id()).add(oneLine(book.title())).add("tác giả: " + oneLine(book.author()))
				.add("danh mục: " + oneLine(book.category())).add("giá: " + price(book.price()))
				.add("còn " + book.quantity() + " cuốn").add("tình trạng: " + book.condition().label());
		if (book.notes() != null) {
			line.add("ghi chú tình trạng: " + oneLine(book.notes()));
		}
		if (book.publisher() != null) {
			line.add("nhà xuất bản: " + oneLine(book.publisher()));
		}
		if (book.year() != null) {
			line.add("năm: " + book.year());
		}
		if (book.description() != null) {
			line.add("giới thiệu: " + oneLine(book.description()));
		}
		return line.toString();
	}

	private static void add(StringJoiner text, String label, String value) {
		if (value != null) {
			text.add("- " + label + ": " + value);
		}
	}

	private static String oneLine(String text) {
		return text.replaceAll("\\s+", " ");
	}

	/** 147000 becomes "147.000 ₫". */
	private static String price(int amount) {
		return String.format(Locale.GERMANY, "%,d ₫", amount);
	}
}
