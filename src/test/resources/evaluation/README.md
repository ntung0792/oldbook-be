# Search evaluation

Measures how good the search of the chatbot is. The design is in the documentation, chatbot design, section 14.12.

```
./mvnw test -Dtest=SearchEvaluation
```

It needs Docker, and Ollama on this computer with `bge-m3` (`ollama pull bge-m3`). It uses its own database and never the store's. It never runs with the other tests. The tables are printed and saved in `target/search-evaluation.md`. The same version gives the same places again, only the times differ. Nothing else should run meanwhile, otherwise the times are wrong.

It compares the search before Sprint 11 (limited to 12 books), words only, meaning only, and both together (hybrid).

The first run makes about 5,000 vectors and takes some minutes. They are kept in the folder `.cache/oldbook-evaluation` of the user, so later runs take about a minute. The folder can be deleted at any time.

| Environment variable | Meaning |
|---|---|
| `OLLAMA_URL` | Another address of Ollama. Normally `http://localhost:11434` |
| `EVALUATION_PROVIDER=openai` with `OPENAI_API_KEY` | Measures `text-embedding-3-large`. **Costs a few cents** the first time |

| File | Contents |
|---|---|
| `works.json` | 4,966 real works from [Wikidata](https://www.wikidata.org/wiki/Wikidata:Licensing) (CC0), read on 2026-12-31. With the 34 sample books of `src/main/resources/sample/books.json` before them, the first 34, 500, 2,000 and 5,000 are the four catalogues |
| `questions.json` | 71 questions with the right results, written before the first measurement |
| `marks.json` | Whether a found book fits a topic. Used for Precision@5 |
| `policies.txt` | Invented policies, not those of the real store |

**Corrections are welcome.** `right` lists the titles of all books that fit a question. In `marks.json`, change `fits`. `EvaluationDataTest` checks that every title exists and is for sale.

**When a search finds books without a mark,** the table says "marks are missing". They are listed in `target/search-evaluation-unmarked.txt` without the name of the search. Add them to `marks.json`, judged only by title, author, category and description.

**Another search** implements `EvaluatedSearch` and is added to the list in `SearchEvaluation`.

## How works.json was made

- Literary works, novels and books with an author and a genre or subject that has a Vietnamese name. First the 1,168 with a Vietnamese title, then those with their original title, the oldest Wikidata entries first.
- Each work appears once. Works that are already among the sample books were left out, also with their original title. Erotic works were left out.
- The description is built from genre and subject. Price, quantity, condition and visibility come from a fixed random start value.

## Limits

- 34 books are few. 12 results are a third of them.
- The descriptions of the larger catalogues are short, alike and without the words of a real seller. Many titles are not Vietnamese. So these catalogues show how the search behaves with more books, and say nothing about its quality in the real store.
- Questions, right results and marks were made by Claude and not by real customers.
