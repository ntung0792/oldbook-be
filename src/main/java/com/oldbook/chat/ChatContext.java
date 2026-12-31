package com.oldbook.chat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.oldbook.catalog.BookForSale;
import com.oldbook.chat.AiService.Message;
import com.oldbook.chat.ChatController.ChatInput;
import com.oldbook.chat.ChatController.Turn;
import com.oldbook.common.PersonalData;
import com.oldbook.common.Text;
import com.oldbook.knowledge.SearchResult;
import com.oldbook.knowledge.SearchResult.Extreme;
import com.oldbook.knowledge.SearchResult.Mode;
import com.oldbook.store.ChatProperties;
import com.oldbook.store.PaymentMethod;
import com.oldbook.store.StoreSettings;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Everything the AI reads: its rules, how the store works, the conversation, and what was found for the question. The
 * parts that change least come first, because the AI service charges less for a beginning that it has read a moment ago.
 *
 * <p>All that depends on the question shares one limited space. What matters most is put in first, see
 * chatbot-design.md, section 14.7.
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
			return Text.words(policies).matches("(.* )?(" + words + ")( .*)?");
		}
	}

	/**
	 * @param messages the conversation, with the question at the end
	 * @param books the number of each book that the AI can read, for example "S3", and its id
	 * @param policies the numbers of the policy parts, for example "C1"
	 * @param leftOut how many books, policy parts and older turns had no space
	 */
	record Context(String instructions, List<Message> messages, Map<String, Long> books, Set<String> policies,
			int leftOut) {
	}

	/** An earlier answer in the form in which the AI gave it, so it knows which books "cuốn đó" can mean. */
	private record EarlierAnswer(String answer, List<Long> bookIds) {
	}

	private static final class Space {

		private int left;

		Space(int characters) {
			left = characters;
		}

		/** For the parts that always fit together. Each part ends with a new line. */
		void use(String text) {
			left -= text.length() + 1;
		}

		boolean useIfFits(String text) {
			boolean fits = text.length() < left;
			if (fits) {
				use(text);
			}
			return fits;
		}
	}

	/** On the safe side: the services counted one token for 1.9 to 3.5 characters of our texts. */
	private static final double CHARACTERS_PER_TOKEN = 1.8;

	private static final int LONGEST_QUESTION = 500;
	private static final int LONGEST_LAST_ANSWER = 2_100;
	private static final int LONGEST_ENTRY = 600;
	private static final int LONGEST_TITLE = 55;
	private static final int LONGEST_AUTHOR = 25;
	/** This many of the best books always fit. */
	private static final int BEST_BOOKS = 5;

	private static final Comparator<BookForSale> CHEAPEST_FIRST =
			Comparator.comparingInt(BookForSale::price).thenComparingLong(BookForSale::id);

	private final int characters;
	private final JsonMapper json;
	private final String instructions;

	ChatContext(ChatProperties properties, JsonMapper json) {
		this.characters = (int) (properties.contextTokens() * CHARACTERS_PER_TOKEN);
		this.json = json;
		try {
			instructions = new ClassPathResource("chat/instructions.txt").getContentAsString(StandardCharsets.UTF_8);
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** An estimate that is higher than what the services count. */
	static int tokens(int characters) {
		return (int) Math.ceil(characters / CHARACTERS_PER_TOKEN);
	}

	/** The books of the earlier answers, the latest answer first. */
	static List<Long> mentionedIn(List<Turn> history) {
		return history.reversed().stream().flatMap(turn -> turn.bookIds().stream()).distinct().toList();
	}

	/**
	 * @param available how many books are for sale
	 * @param books the found and the mentioned books, as far as they can be bought now
	 */
	Context build(StoreSettings store, int available, SearchResult found, List<BookForSale> books, ChatInput input) {
		Map<Long, BookForSale> byId = books.stream().collect(Collectors.toMap(BookForSale::id, book -> book));
		List<Long> mentionedIds = mentionedIn(input.history());
		// The place in this list is the number of the book.
		List<BookForSale> all = Stream.concat(found.books().stream(), mentionedIds.stream()).distinct().map(byId::get)
				.filter(Objects::nonNull).toList();
		List<BookForSale> mentioned = mentionedIds.stream().map(byId::get).filter(Objects::nonNull)
				.sorted(CHEAPEST_FIRST).toList();
		int foundBooks = (int) found.books().stream().filter(byId::containsKey).count();
		int best = Math.min(BEST_BOOKS, foundBooks);

		// 1 and 2: the question and the turn before it.
		Space space = new Space(characters);
		LinkedList<Message> messages = new LinkedList<>();
		messages.add(new Message("user", Text.shorten(PersonalData.hide(input.question()), LONGEST_QUESTION)));
		space.use(messages.getFirst().content());
		if (!input.history().isEmpty()) {
			List<Message> last = messages(input.history().getLast(), LONGEST_LAST_ANSWER);
			last.forEach(message -> space.use(message.content()));
			messages.addAll(0, last);
		}

		// 3: the mentioned books. The best books get a complete entry below, so they need no short one.
		Map<Integer, String> lines = new TreeMap<>();
		for (int i = best; i < all.size(); i++) {
			if (mentionedIds.contains(all.get(i).id())) {
				lines.put(i, shortEntry(i, all.get(i)));
				space.use(lines.get(i));
			}
		}
		List<String> extremes = mentioned.isEmpty() ? List.of()
				: List.of("- Rẻ nhất trong những cuốn đã nhắc: " + titles(mentioned, mentioned.getFirst().price()),
						"- Đắt nhất trong những cuốn đã nhắc: " + titles(mentioned, mentioned.getLast().price()));
		extremes.forEach(space::use);

		// The search has compared all books. The AI only sees some, so it could not know this.
		String first = found.first() == null || best == 0 || !found.books().getFirst().equals(all.getFirst().id()) ? null
				: "- " + (found.first() == Extreme.CHEAPEST ? "Rẻ" : "Đắt") + " nhất trong toàn tiệm, đã so sánh tất cả"
						+ " sách: " + titles(all.subList(0, 1), all.getFirst().price());
		if (first != null) {
			space.use(first);
		}

		// 4: the best results.
		Map<Integer, String> entries = new TreeMap<>();
		for (int i = 0; i < best; i++) {
			entries.put(i, entry(i, all.get(i), mentionedIds.contains(all.get(i).id())));
			space.use(entries.get(i));
		}
		Map<Integer, String> policies = new TreeMap<>();
		if (!found.policies().isEmpty()) {
			policies.put(0, "[C1] " + found.policies().getFirst());
			space.use(policies.get(0));
		}

		// 5: the other results by their place, then complete entries for mentioned books that were not found.
		for (int place = 1; place < Math.max(found.policies().size(), all.size() - best + 1); place++) {
			if (place < found.policies().size()) {
				String part = "[C" + (place + 1) + "] " + found.policies().get(place);
				if (space.useIfFits(part)) {
					policies.put(place, part);
				}
			}
			int book = best + place - 1;
			if (book < all.size()) {
				String entry = entry(book, all.get(book), lines.containsKey(book));
				if (space.useIfFits(entry)) {
					entries.put(book, entry);
					lines.remove(book);
				}
			}
		}

		// 6: older turns. Without a gap, because the AI could not follow the conversation otherwise.
		int turns = Math.min(1, input.history().size());
		while (turns < input.history().size()) {
			List<Message> turn = messages(input.history().get(input.history().size() - 1 - turns), Integer.MAX_VALUE);
			if (!space.useIfFits(turn.get(0).content() + "\n" + turn.get(1).content())) {
				break;
			}
			messages.addAll(0, turn);
			turns++;
		}

		Set<Integer> readable = new TreeSet<>(entries.keySet());
		readable.addAll(lines.keySet());
		int leftOut = all.size() - readable.size() + found.policies().size() - policies.size()
				+ input.history().size() - turns;
		String text = text(store, available, found, policies.values(),
				entries.keySet().stream().sorted(Comparator.comparing(all::get, CHEAPEST_FIRST)).map(entries::get).toList(),
				lines.values(), extremes, first);
		return new Context(text, List.copyOf(messages),
				readable.stream().collect(Collectors.toMap(i -> "S" + (i + 1), i -> all.get(i).id())),
				policies.keySet().stream().map(i -> "C" + (i + 1)).collect(Collectors.toSet()), leftOut);
	}

	private List<Message> messages(Turn turn, int longestAnswer) {
		String answer = PersonalData.hide(turn.answer());
		String content = json.writeValueAsString(new EarlierAnswer(answer, turn.bookIds()));
		while (content.length() > longestAnswer) {
			// Characters such as quotation marks need more space in JSON, so once is not always enough.
			answer = Text.shorten(answer, Math.max(1, answer.length() - (content.length() - longestAnswer)));
			content = json.writeValueAsString(new EarlierAnswer(answer, turn.bookIds()));
		}
		return List.of(new Message("user", Text.shorten(PersonalData.hide(turn.question()), LONGEST_QUESTION)),
				new Message("assistant", content));
	}

	/**
	 * @param entries complete entries of books, the cheapest first
	 * @param lines short entries of mentioned books
	 * @param extremes the cheapest and most expensive of the mentioned books
	 * @param first the cheapest or most expensive of the store, or null
	 */
	private String text(StoreSettings store, int available, SearchResult found, Collection<String> policies,
			List<String> entries, Collection<String> lines, List<String> extremes, String first) {
		StringJoiner text = new StringJoiner("\n").add(instructions);
		text.add("# Thông tin tiệm");
		add(text, "Tên", store.name());
		add(text, "Địa chỉ", store.address());
		add(text, "Điện thoại và Zalo", store.phone());
		add(text, "Email", store.email());
		if (store.isCheckoutOpen()) {
			add(text, "Phí giao hàng mỗi đơn", store.deliveryFee() == 0 ? "miễn phí" : price(store.deliveryFee())
					+ (store.freeDeliveryFrom() == null ? ""
							: ", miễn phí cho đơn có tiền sách từ " + price(store.freeDeliveryFrom())));
			add(text, "Cách thanh toán", store.paymentMethods().contains(PaymentMethod.BANK_TRANSFER)
					? "tiền mặt khi nhận hàng, hoặc chuyển khoản" : "tiền mặt khi nhận hàng");
		}
		else {
			text.add("- Hiện tiệm chưa nhận đơn trên trang web. Khách liên hệ tiệm để mua.");
		}

		text.add("").add("# Chính sách của tiệm");
		if (!policies.isEmpty()) {
			text.add("<chinh_sach>");
			policies.forEach(text::add);
			text.add("</chinh_sach>");
		}
		for (Topic topic : Topic.values()) {
			if (store.policies() == null || !topic.isIn(store.policies())) {
				add(text, topic.label, "chưa công bố");
			}
		}
		if (store.policies() != null && (policies.isEmpty() || policies.size() < found.policies().size())) {
			text.add("- Đây chỉ là một phần chính sách. Điều gì không thấy ở đây thì không nói là tiệm chưa công bố. Hãy nói"
					+ " là bạn chưa tìm thấy, và mời khách xem trang Chính sách hoặc liên hệ tiệm.");
		}
		else {
			text.add("- Điều gì không có ở đây thì tiệm chưa công bố. Khi đó hãy trả lời theo mẫu: \"Tiệm chưa công bố"
					+ " thông tin về ... Bạn gọi hoặc nhắn Zalo cho tiệm theo số điện thoại bên dưới nhé.\"");
		}

		text.add("").add("# Sách tìm được cho câu hỏi này");
		if (available == 0) {
			text.add("Hiện tiệm không có cuốn nào đang bán.");
		}
		else {
			text.add(("Tiệm đang bán %d cuốn khác nhau. Dưới đây chỉ là những cuốn tìm được cho câu hỏi này, không phải tất"
					+ " cả.").formatted(available));
			if (found.books().isEmpty()) {
				text.add(found.how() == Mode.HYBRID
						? "Không tìm thấy cuốn nào phù hợp. Hãy nói là bạn chưa tìm thấy, và hỏi lại một câu hoặc mời khách tìm"
								+ " trên trang chủ."
						: "Lần này việc tìm kiếm bị hạn chế và chưa thấy cuốn nào. Đừng kết luận là không có cuốn phù hợp. Nếu"
								+ " khách tìm sách, hãy nói là lần này bạn chưa tìm được, và mời khách tìm trên trang chủ hoặc"
								+ " liên hệ tiệm theo số điện thoại.");
			}
		}
		if (!entries.isEmpty()) {
			// Sorted by price, because the AI makes mistakes when it has to compare many prices itself.
			text.add("Sách xếp theo giá, từ rẻ nhất đến đắt nhất.");
			entries.forEach(text::add);
		}
		if (first != null) {
			text.add(first);
		}
		if (!extremes.isEmpty()) {
			text.add("").add("# Những cuốn đã nhắc trong cuộc trò chuyện");
			lines.forEach(text::add);
			extremes.forEach(text::add);
		}
		return text.toString();
	}

	/** Two books can both be the cheapest. */
	private static String titles(List<BookForSale> books, int price) {
		List<String> titles = books.stream().filter(book -> book.price() == price)
				.map(book -> Text.shorten(oneLine(book.title()), LONGEST_TITLE)).toList();
		return String.join(", ", titles.subList(0, Math.min(3, titles.size())))
				+ (titles.size() > 3 ? " và " + (titles.size() - 3) + " cuốn khác" : "") + ", " + price(price);
	}

	private static String shortEntry(int place, BookForSale book) {
		return "- [S%d] id %d | %s | %s | %s | %s | còn %d cuốn".formatted(place + 1, book.id(),
				Text.shorten(oneLine(book.title()), LONGEST_TITLE), Text.shorten(oneLine(book.author()), LONGEST_AUTHOR),
				price(book.price()), book.condition().label(), book.quantity());
	}

	private static String entry(int place, BookForSale book, boolean mentioned) {
		StringBuilder line = new StringBuilder("- [S%d] id %d | %s | tác giả: %s | danh mục: %s | giá: %s | còn %d cuốn"
				.formatted(place + 1, book.id(), oneLine(book.title()), Text.shorten(oneLine(book.author()), 100),
						Text.shorten(oneLine(book.category()), 50), price(book.price()), book.quantity()))
				.append(" | tình trạng: ").append(book.condition().label()).append(mentioned ? " | đã nhắc" : "");
		// The description comes last, so it is the first to be shortened.
		addIfFits(line, "ghi chú tình trạng", book.notes());
		addIfFits(line, "nhà xuất bản", book.publisher());
		addIfFits(line, "năm", book.year() == null ? null : book.year().toString());
		addIfFits(line, "giới thiệu", book.description());
		return line.toString();
	}

	private static void addIfFits(StringBuilder line, String label, String value) {
		String start = " | " + label + ": ";
		int left = LONGEST_ENTRY - line.length() - start.length();
		if (value != null && left >= Math.min(20, value.length())) {
			line.append(start).append(Text.shorten(oneLine(value), left));
		}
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
