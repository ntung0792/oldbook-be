package com.oldbook.assistant;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.oldbook.catalog.Book;
import com.oldbook.catalog.BookRepository;
import com.oldbook.catalog.BookSearch;
import com.oldbook.catalog.BookStatus;
import com.oldbook.catalog.BookViews.BookCard;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Finds books for the chatbot. Only available books that fit the filters can ever come out. */
@Component
class BookFinder {

	/** What the reader asked for. Any part except the phrase may be missing. */
	record Wish(String phrase, String titleOrAuthor, Long minPrice, Long maxPrice, String category) {
	}

	/** A book as the model sees it. */
	record Candidate(long id, String title, String author, String category, long priceVnd, String description) {
	}

	private static final int MOST = 8;
	private static final String FITS = """
			b.status = 'AVAILABLE'
			and (cast(:min as bigint) is null or b.price_vnd >= :min)
			and (cast(:max as bigint) is null or b.price_vnd <= :max)
			and (cast(:category as text) is null or c.slug = :category)""";

	/** Words too common to say anything about a title. Written without accents. */
	private static final Set<String> COMMON = Set.of("sach", "cuon", "quyen", "toi", "minh", "ban", "tim", "muon",
			"can", "cho", "cua", "nao", "khong", "duoc", "mot", "nhung", "cac", "nhieu", "hay", "voi", "the", "co", "la",
			"va", "ve", "gia", "duoi", "tren", "khoang", "nghin", "ngan", "dong", "doc", "mua", "gi", "nhe", "xin", "chao",
			"tac", "truyen", "loai", "thich", "goi", "y", "de", "o", "a", "nha", "em", "anh", "chi", "ai", "hon", "re");

	private final JdbcClient jdbc;
	private final BookRepository books;
	private final AssistantProperties settings;

	BookFinder(JdbcClient jdbc, BookRepository books, AssistantProperties settings) {
		this.jdbc = jdbc;
		this.books = books;
		this.settings = settings;
	}

	/** Title or author matches first, then the closest by meaning. */
	List<Candidate> find(Wish wish, float[] meaning) {
		Map<Long, Candidate> found = new LinkedHashMap<>();
		if (wish.titleOrAuthor() != null) {
			List<String> words = BookSearch.words(wish.titleOrAuthor());
			if (!words.isEmpty()) {
				select(wish, "b.search_text like all (:words)", "b.listed_at desc", MOST / 2)
						.param("words", words.stream().map(w -> "%" + w + "%").toArray(String[]::new))
						.query(Candidate.class).list().forEach(book -> found.put(book.id(), book));
			}
		}
		select(wish, "b.embedding <=> cast(:meaning as vector) <= :distance", "b.embedding <=> cast(:meaning as vector)", MOST)
				.param("meaning", BookKnowledge.literal(meaning)).param("distance", settings.maxDistance())
				.query(Candidate.class).list().forEach(book -> found.putIfAbsent(book.id(), book));
		return found.values().stream().limit(MOST).toList();
	}

	private JdbcClient.StatementSpec select(Wish wish, String condition, String order, int limit) {
		return jdbc.sql("select b.id, b.title, b.author, c.name as category, b.price_vnd, left(b.description, 1200) as description"
				+ " from book b join category c on c.id = b.category_id where " + FITS + " and " + condition
				+ " order by " + order + " limit " + limit)
				.param("min", wish.minPrice()).param("max", wish.maxPrice()).param("category", wish.category());
	}

	/** Reads the books again, so that one sold, deleted or repriced meanwhile drops out. */
	@Transactional(readOnly = true)
	public Map<Long, BookCard> stillFitting(Collection<Long> ids, Wish wish) {
		return books.findAllById(ids).stream()
				.filter(book -> book.getStatus() == BookStatus.AVAILABLE)
				.filter(book -> wish.minPrice() == null || book.getPriceVnd() >= wish.minPrice())
				.filter(book -> wish.maxPrice() == null || book.getPriceVnd() <= wish.maxPrice())
				.collect(Collectors.toMap(Book::getId, BookCard::of));
	}

	/** Ordinary search without AI: books whose title or author shares the most words with the question. */
	@Transactional(readOnly = true)
	public List<BookCard> byWords(String question) {
		List<String> words = new ArrayList<>(BookSearch.words(question).stream()
				.filter(word -> word.length() > 1 && !COMMON.contains(word)).toList());
		if (words.isEmpty()) {
			return List.of();
		}
		List<Long> ids = jdbc.sql("""
				select id from (
				  select b.id, b.listed_at, (select count(*) from unnest(cast(:words as text[])) w
				    where ' ' || b.search_text || ' ' like '% ' || w || ' %') as hits
				  from book b where b.status = 'AVAILABLE') scored
				where hits >= :needed order by hits desc, listed_at desc limit 5""")
				.param("words", words.toArray(String[]::new)).param("needed", Math.min(2, words.size()))
				.query(Long.class).list();
		Map<Long, Book> byId = books.findAllById(ids).stream().collect(Collectors.toMap(Book::getId, Function.identity()));
		return ids.stream().filter(byId::containsKey).map(id -> BookCard.of(byId.get(id))).toList();
	}
}
