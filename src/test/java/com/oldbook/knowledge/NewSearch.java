package com.oldbook.knowledge;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import com.oldbook.chat.EvaluatedSearch;
import com.oldbook.chat.EvaluationData;
import com.oldbook.chat.EvaluationData.Question;
import com.oldbook.chat.EvaluationData.TestBook;
import com.oldbook.common.Text;
import com.oldbook.knowledge.SearchResult.Mode;
import com.oldbook.store.ChatProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The search of this package for the evaluation, with real vectors and a real database. */
public final class NewSearch implements EvaluatedSearch {

	public enum Kind {
		WORDS("Words only"), MEANING("Meaning only"), HYBRID("Hybrid");

		private final String label;

		Kind(String label) {
			this.label = label;
		}
	}

	private static final int BOOKS = 12;
	private static final int POLICY_PARTS = 3;

	/** The catalogue in the database and the model. The searches share it. */
	public static final class Catalogue {

		private final JdbcClient jdbc;
		private final NamedParameterJdbcTemplate batch;
		private final SearchQueries queries;
		private final Embeddings embeddings;
		private int size;

		/** @param provider "ollama" or "openai" */
		public Catalogue(JdbcClient jdbc, NamedParameterJdbcTemplate batch, String provider, String key, String ollama) {
			this.jdbc = jdbc;
			this.batch = batch;
			queries = new SearchQueries(jdbc);
			embeddings = new SavedEmbeddings(new EmbeddingProperties(provider, "", Duration.ofMinutes(1),
					Duration.ofMinutes(2)), services(key, ollama));
		}

		public String model() {
			return embeddings.modelId();
		}

		/** The larger catalogues contain the smaller ones, so only the missing books are added. */
		private void fill(int newSize) {
			if (size == newSize) {
				return;
			}
			KnowledgeDocuments documents = new KnowledgeDocuments(jdbc, batch);
			if (size == 0) {
				for (String table : List.of("book", "category", "knowledge_document")) {
					jdbc.sql("DELETE FROM " + table).update();
				}
				jdbc.sql("UPDATE store_setting SET policies = :text").param("text", EvaluationData.POLICIES).update();
				documents.updatePolicies();
			}
			if (newSize < size) {
				throw new IllegalStateException("Measure the smaller catalogues first");
			}
			List<TestBook> books = EvaluationData.BOOKS.subList(size, newSize);
			batch.batchUpdate("INSERT INTO category (name) SELECT :name WHERE NOT EXISTS"
					+ " (SELECT 1 FROM category WHERE name = :name)", books.stream().map(TestBook::category).distinct()
							.map(name -> new MapSqlParameterSource("name", name)).toArray(SqlParameterSource[]::new));
			batch.batchUpdate("""
					INSERT INTO book (id, title, author, category_id, condition, price, quantity, visible, publisher,
					    published_year, description, search_text)
					SELECT :id, :title, :author, id, :condition, :price, :quantity, :visible, :publisher,
					    cast(:year AS integer), :description, :search FROM category WHERE name = :category
					""", books.stream().map(book -> new MapSqlParameterSource("id", EvaluationData.id(book))
							.addValue("title", book.title()).addValue("author", book.author())
							.addValue("category", book.category()).addValue("condition", book.condition().name())
							.addValue("price", book.price()).addValue("quantity", book.quantity())
							.addValue("visible", book.visible()).addValue("publisher", book.publisher())
							.addValue("year", book.publishedYear()).addValue("description", book.description())
							.addValue("search", Text.forSearch(book.title() + " " + book.author())))
					.toArray(SqlParameterSource[]::new));
			documents.updateBooks(books.stream().map(EvaluationData::id).toList());
			new EmbeddingTask(new EmbeddingQueue(jdbc), embeddings, new SimpleMeterRegistry()).work();
			jdbc.sql("ANALYZE").update();
			size = newSize;
			if (jdbc.sql("SELECT count(*) FROM knowledge_document WHERE status <> 'READY'").query(Long.class).single() > 0) {
				throw new IllegalStateException("Some texts have no vector");
			}
		}

		/**
		 * The time of the search alone, with four questions at once, in milliseconds. The vectors of the questions are
		 * known already.
		 */
		public List<Double> times(int newSize, int searches) throws Exception {
			fill(newSize);
			NewSearch search = new NewSearch(this, Kind.HYBRID);
			List<Callable<Double>> work = IntStream.range(0, searches).<Callable<Double>>mapToObj(i -> () -> {
				Question question = EvaluationData.QUESTIONS.get(i % EvaluationData.QUESTIONS.size());
				long start = System.nanoTime();
				search.search(question);
				return (System.nanoTime() - start) / 1_000_000.0;
			}).toList();
			try (ExecutorService visitors = Executors.newFixedThreadPool(4)) {
				visitors.invokeAll(work.subList(0, 20));
				List<Double> times = new ArrayList<>();
				for (Future<Double> time : visitors.invokeAll(work)) {
					times.add(time.get());
				}
				return times.stream().sorted().toList();
			}
		}
	}

	private final Catalogue catalogue;
	private final Kind kind;
	private final KnowledgeSearch search;

	public NewSearch(Catalogue catalogue, Kind kind) {
		this.catalogue = catalogue;
		this.kind = kind;
		Embeddings off = new Embeddings(new EmbeddingProperties("", "", null, null), services("", ""));
		search = new KnowledgeSearch(catalogue.queries, kind == Kind.WORDS ? off : catalogue.embeddings,
				new SearchProperties(BOOKS, POLICY_PARTS), new SimpleMeterRegistry());
	}

	@Override
	public String name() {
		return kind.label;
	}

	@Override
	public void prepare(int size) {
		catalogue.fill(size);
	}

	@Override
	public Found find(Question question) {
		if (kind == Kind.MEANING) {
			QuestionText wish = QuestionText.of(question.question());
			List<float[]> vectors = catalogue.embeddings.ofQuestion(question.earlier() == null ? List.of(question.question())
					: List.of(question.question(), question.earlier() + "\n" + question.question()));
			return new Found(catalogue.queries.booksByMeaning(vectors, catalogue.model(), wish).stream().limit(BOOKS).toList(),
					catalogue.queries.contents(catalogue.queries.policiesByMeaning(vectors, catalogue.model()).stream()
							.limit(POLICY_PARTS).toList()), null);
		}
		SearchResult result = search(question);
		return new Found(result.books(), result.policies(), null);
	}

	private SearchResult search(Question question) {
		SearchResult result = search.find(question.question(), question.earlier());
		if (result.how() != (kind == Kind.WORDS ? Mode.WORDS_ONLY : Mode.HYBRID)) {
			throw new IllegalStateException("The search by meaning failed: " + result.reason());
		}
		return result;
	}

	private static ChatProperties services(String key, String ollama) {
		ChatProperties.Service service = new ChatProperties.Service(key, "m", "https://api.openai.com/v1",
				Duration.ofSeconds(1));
		return new ChatProperties(List.of(), Duration.ofSeconds(1), service, service,
				new ChatProperties.Ollama(ollama, "m", 8_192, Duration.ofSeconds(1)));
	}

	/** Keeps the vectors on this computer, so a text costs time and money only once for each model. */
	private static final class SavedEmbeddings extends Embeddings {

		private final Path folder;

		SavedEmbeddings(EmbeddingProperties properties, ChatProperties services) {
			super(properties, services);
			folder = Path.of(System.getProperty("user.home"), ".cache", "oldbook-evaluation",
					properties.id().replace('/', '_'));
		}

		@Override
		List<float[]> of(List<String> texts) {
			try {
				Files.createDirectories(folder);
				List<String> missing = texts.stream().distinct().filter(text -> !Files.exists(file(text))).toList();
				if (!missing.isEmpty()) {
					List<float[]> vectors = super.of(missing);
					for (int i = 0; i < missing.size(); i++) {
						ByteBuffer bytes = ByteBuffer.allocate(EmbeddingProperties.LENGTH * Float.BYTES);
						bytes.asFloatBuffer().put(vectors.get(i));
						Files.write(file(missing.get(i)), bytes.array());
					}
				}
				List<float[]> all = new ArrayList<>();
				for (String text : texts) {
					float[] vector = new float[EmbeddingProperties.LENGTH];
					ByteBuffer.wrap(Files.readAllBytes(file(text))).asFloatBuffer().get(vector);
					all.add(vector);
				}
				return all;
			}
			catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}

		@Override
		List<float[]> ofQuestion(List<String> texts) {
			return of(texts);
		}

		@Override
		void loadIfNeeded() {
			// The first group waits long enough.
		}

		private Path file(String text) {
			return folder.resolve(UUID.nameUUIDFromBytes(text.getBytes(StandardCharsets.UTF_8)) + ".vector");
		}
	}
}
