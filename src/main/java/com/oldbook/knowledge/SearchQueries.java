package com.oldbook.knowledge;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.oldbook.knowledge.QuestionText.Pair;
import com.oldbook.knowledge.SearchResult.Extreme;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Repository;

/**
 * Finds books that can be bought now, and parts of the policies. Price and stock always come from the book itself. Each
 * query returns a limited number of rows, whatever the size of the catalogue.
 *
 * <p>What is made of the question is written into FROM. In WHERE or ORDER BY, the database would make it again for each
 * book, and reading 1,024 numbers from a text takes much longer than comparing them.
 */
@Repository
class SearchQueries {

	static final int CANDIDATES = 20;
	/** Many more than can be shown, because some are refused when their accents are compared. */
	static final int MOST_NAMES = 100;

	private static final String FOR_SALE = "b.visible AND b.quantity > 0 AND b.price BETWEEN :min AND :max";

	/** The same as {@link Passage#words}. */
	private static final String WORDS_OF = """
			trim(regexp_replace(replace(lower(regexp_replace(normalize(%s, NFD), U&'[\\0300-\\036F]+', '', 'g')),
			    'đ', 'd'), '[^[:alnum:]]+', ' ', 'g'))""";

	private static final String SEARCHED = "to_tsquery('simple', :words) AS searched,"
			+ " to_tsquery('simple', cast(:pairs AS text)) AS neighbours";

	/**
	 * A title, author or heading counts 3 times as much as the rest, and so do two neighbours together. CASE is necessary,
	 * because ts_rank gives points to both words also when they are not neighbours.
	 */
	private static final String WEIGHTS = "'{0.33, 0.33, 0.33, 1}'";
	private static final String POINTS = "ts_rank(" + WEIGHTS + ", d.words, searched)"
			+ " + CASE WHEN d.words @@ neighbours THEN 3 * ts_rank(" + WEIGHTS + ", d.words, neighbours) ELSE 0 END";

	record NamedBook(long id, String title, String author, int price) {
	}

	private final JdbcClient jdbc;

	SearchQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Books whose complete title or author stands in the question, compared without accents. A name needs two words, so
	 * two neighbours of the question must be neighbours in the name too. This quick search comes first.
	 */
	List<NamedBook> booksByName(String question, QuestionText wish) {
		List<String> words = QuestionText.split(Passage.words(question));
		if (words.size() < 2) {
			return List.of();
		}
		String pairs = IntStream.range(1, words.size())
				.mapToObj(i -> "'" + words.get(i - 1) + "':A <-> '" + words.get(i) + "':A").distinct()
				.collect(Collectors.joining(" | "));
		return forSale("""
				WITH possible AS MATERIALIZED (
				    SELECT DISTINCT b.id, b.title, b.author, b.price
				    FROM knowledge_document d JOIN book b ON b.id = d.book_id,
				        to_tsquery('simple', :pairs) AS searched
				    WHERE %s AND d.words @@ searched
				), names AS MATERIALIZED (
				    SELECT id, title, author, price, %s AS title_words, %s AS author_words FROM possible
				)
				SELECT id, title, author, price FROM names
				WHERE title_words LIKE '%% %%' AND position(' ' || title_words || ' ' IN :question) > 0
				   OR author_words LIKE '%% %%' AND position(' ' || author_words || ' ' IN :question) > 0
				ORDER BY position(' ' || title_words || ' ' IN :question) > 0 DESC, id DESC LIMIT :limit
				""".formatted(FOR_SALE, WORDS_OF.formatted("title"), WORDS_OF.formatted("author")), wish)
				.param("pairs", pairs).param("question", " " + String.join(" ", words) + " ")
				.param("limit", MOST_NAMES).query(NamedBook.class).list();
	}

	/**
	 * A book with several texts counts with its best one.
	 *
	 * @param text its words are searched
	 * @param wish its price limits count
	 */
	List<Long> booksByWords(QuestionText text, QuestionText wish) {
		if (text.words().isEmpty()) {
			return List.of();
		}
		return forSale("""
				SELECT b.id FROM knowledge_document d JOIN book b ON b.id = d.book_id, %s
				WHERE %s AND d.words @@ searched
				GROUP BY b.id ORDER BY max(%s) DESC, b.id DESC LIMIT :limit
				""".formatted(SEARCHED, FOR_SALE, POINTS), wish)
				.param("words", anyOf(text.words())).param("pairs", anyPairOf(text.pairs())).param("limit", CANDIDATES).query(Long.class).list();
	}

	/** @param vectors of the question, and of the earlier and this question together. The nearer one counts. */
	List<Long> booksByMeaning(List<float[]> vectors, String model, QuestionText wish) {
		return withVectors(forSale("""
				WITH asked AS MATERIALIZED (%s)
				SELECT b.id FROM knowledge_document d JOIN book b ON b.id = d.book_id, asked
				WHERE %s AND d.embedding_model = :model
				GROUP BY b.id ORDER BY min(d.embedding <=> asked.vector), b.id DESC LIMIT :limit
				""".formatted(rows(vectors), FOR_SALE), wish), vectors)
				.param("model", model).param("limit", CANDIDATES).query(Long.class).list();
	}

	/** @param categories empty for all */
	List<Long> booksByPrice(QuestionText wish, List<Long> categories, int limit) {
		return forSale("""
				SELECT b.id FROM book b WHERE %s AND (cardinality(:categories) = 0 OR b.category_id = ANY(:categories))
				ORDER BY b.price %s, b.id DESC LIMIT :limit
				""".formatted(FOR_SALE, wish.extreme() == Extreme.CHEAPEST ? "" : "DESC"), wish)
				.param("categories", categories.toArray(Long[]::new)).param("limit", limit).query(Long.class).list();
	}

	/** The few categories whose name stands in the question. */
	List<Long> categoriesIn(String question) {
		return jdbc.sql("SELECT id, name FROM category")
				.query((row, number) -> QuestionText.contains(question, row.getString("name")) ? row.getLong("id") : null)
				.list().stream().filter(id -> id != null).toList();
	}

	List<Long> policiesByWords(QuestionText text) {
		if (text.words().isEmpty()) {
			return List.of();
		}
		return jdbc.sql("""
				SELECT d.id FROM knowledge_document d, %s WHERE d.kind = 'POLICY' AND d.words @@ searched
				ORDER BY %s DESC, d.id DESC LIMIT :limit
				""".formatted(SEARCHED, POINTS))
				.param("words", anyOf(text.words())).param("pairs", anyPairOf(text.pairs())).param("limit", CANDIDATES).query(Long.class).list();
	}

	List<Long> policiesByMeaning(List<float[]> vectors, String model) {
		return withVectors(jdbc.sql("""
				WITH asked AS MATERIALIZED (%s)
				SELECT d.id FROM knowledge_document d, asked WHERE d.kind = 'POLICY' AND d.embedding_model = :model
				GROUP BY d.id ORDER BY min(d.embedding <=> asked.vector), d.id DESC LIMIT :limit
				""".formatted(rows(vectors))), vectors)
				.param("model", model).param("limit", CANDIDATES).query(Long.class).list();
	}

	/** All parts, in the order of the text. */
	List<Long> policies() {
		return jdbc.sql("SELECT id FROM knowledge_document WHERE kind = 'POLICY' ORDER BY part").query(Long.class).list();
	}

	/** In the order of the ids. */
	List<String> contents(List<Long> ids) {
		return jdbc.sql("""
				SELECT content FROM knowledge_document WHERE id = ANY(:ids) ORDER BY array_position(:ids, id)
				""").param("ids", ids.toArray(Long[]::new)).query(String.class).list();
	}

	boolean hasVectors(String model) {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM knowledge_document WHERE embedding_model = :model)")
				.param("model", model).query(Boolean.class).single();
	}

	private StatementSpec forSale(String sql, QuestionText wish) {
		return jdbc.sql(sql).param("min", wish.minPrice()).param("max", wish.maxPrice());
	}

	private static String anyOf(List<String> words) {
		return words.stream().map(word -> "'" + word + "'").collect(Collectors.joining(" | "));
	}

	/** Null when there are none. */
	private static String anyPairOf(List<Pair> pairs) {
		return pairs.isEmpty() ? null : pairs.stream().map(pair -> "'" + pair.first() + "' <-> '" + pair.second() + "'")
				.collect(Collectors.joining(" | "));
	}

	private static String rows(List<float[]> vectors) {
		return IntStream.range(0, vectors.size()).mapToObj(i -> "SELECT cast(:vector" + i + " AS vector) AS vector")
				.collect(Collectors.joining(" UNION ALL "));
	}

	private static StatementSpec withVectors(StatementSpec query, List<float[]> vectors) {
		StatementSpec complete = query;
		for (int i = 0; i < vectors.size(); i++) {
			complete = complete.param("vector" + i, Arrays.toString(vectors.get(i)));
		}
		return complete;
	}
}
