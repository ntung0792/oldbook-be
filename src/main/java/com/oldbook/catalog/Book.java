package com.oldbook.catalog;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import com.oldbook.common.ApiException;
import com.oldbook.common.FieldMessage;
import com.oldbook.common.VietnameseText;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Version;

/** One physical book. Only complete books can leave the draft state. */
@Entity
public class Book {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;
	private String title;
	private String author;
	private Long priceVnd;
	@ManyToOne(fetch = FetchType.LAZY)
	private Category category;
	private String description;
	private String publisher;
	private Integer publicationYear;
	private String language;
	private String isbn;
	@Enumerated(EnumType.STRING)
	private BookStatus status = BookStatus.DRAFT;
	private Instant listedAt;
	private String cover;
	private String searchText;
	private String contentHash;
	private Instant createdAt;
	private Instant updatedAt;
	@Version
	private int version;

	void edit(BookInput input, Category category) {
		this.title = input.title();
		this.author = input.author();
		this.priceVnd = input.priceVnd();
		this.category = category;
		this.description = input.description();
		this.publisher = input.publisher();
		this.publicationYear = input.publicationYear();
		this.language = input.language();
		this.isbn = input.isbn();
		this.searchText = (VietnameseText.plain(title) + " " + VietnameseText.plain(author) + " "
				+ (isbn == null ? "" : isbn.toLowerCase())).strip();
		this.contentHash = sha256(knowledge());
		if (status != BookStatus.DRAFT) {
			requireComplete();
		}
	}

	/** The text the chatbot searches by meaning. Price and state are left out because they are read live. */
	public String knowledge() {
		StringBuilder text = new StringBuilder(title);
		line(text, "Tác giả", author);
		line(text, "Thể loại", category == null ? null : category.getName());
		line(text, "Nhà xuất bản", publisher);
		line(text, "Năm", publicationYear);
		line(text, "Ngôn ngữ", language);
		line(text, "Mô tả", description);
		return text.toString();
	}

	private static void line(StringBuilder text, String name, Object value) {
		if (value != null) {
			text.append('\n').append(name).append(": ").append(value);
		}
	}

	private static String sha256(String text) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	void changeStatus(BookStatus newStatus, Instant now) {
		if (newStatus != BookStatus.DRAFT) {
			requireComplete();
			if (listedAt == null) {
				listedAt = now;
			}
		}
		status = newStatus;
	}

	/** Returns the previous cover file, or null. */
	String replaceCover(String file) {
		String previous = cover;
		cover = file;
		return previous;
	}

	private void requireComplete() {
		List<FieldMessage> missing = new ArrayList<>();
		if (author == null) {
			missing.add(new FieldMessage("author", "Cần có tác giả để đăng bán. Nếu không rõ, ghi \"Không rõ\"."));
		}
		if (priceVnd == null) {
			missing.add(new FieldMessage("priceVnd", "Cần có giá để đăng bán."));
		}
		if (category == null) {
			missing.add(new FieldMessage("categoryId", "Cần chọn thể loại để đăng bán."));
		}
		if (!missing.isEmpty()) {
			throw ApiException.invalid(missing);
		}
	}

	@PrePersist
	void created() {
		createdAt = Instant.now();
		updatedAt = createdAt;
	}

	@PreUpdate
	void updated() {
		updatedAt = Instant.now();
	}

	public Long getId() {
		return id;
	}

	public String getReference() {
		return "OB-%06d".formatted(id);
	}

	public String getSlug() {
		return VietnameseText.slug(title);
	}

	public String getTitle() {
		return title;
	}

	public String getAuthor() {
		return author;
	}

	public Long getPriceVnd() {
		return priceVnd;
	}

	public Category getCategory() {
		return category;
	}

	public String getDescription() {
		return description;
	}

	public String getPublisher() {
		return publisher;
	}

	public Integer getPublicationYear() {
		return publicationYear;
	}

	public String getLanguage() {
		return language;
	}

	public String getIsbn() {
		return isbn;
	}

	public BookStatus getStatus() {
		return status;
	}

	public String getContentHash() {
		return contentHash;
	}

	public Instant getListedAt() {
		return listedAt;
	}

	public String getCover() {
		return cover;
	}

	public int getVersion() {
		return version;
	}
}
