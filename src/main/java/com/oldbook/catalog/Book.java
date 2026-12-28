package com.oldbook.catalog;

import com.oldbook.common.Text;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import org.hibernate.annotations.Formula;

@Entity
public class Book {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	private String title;

	private String author;

	@ManyToOne(fetch = FetchType.LAZY)
	private Category category;

	@Enumerated(EnumType.STRING)
	private BookCondition condition;

	/** Only for sorting: 1 is the best condition. The database keeps the names, which have no useful order. */
	@Formula("case condition when 'LIKE_NEW' then 1 when 'GOOD' then 2 when 'FAIR' then 3 else 4 end")
	private int conditionRank;

	private String conditionNotes;

	private int price;

	/** Copies still available for sale. Copies in orders are not included. */
	private int quantity;

	private boolean visible;

	private String publisher;

	private Integer publishedYear;

	private String description;

	private String searchText;

	/** Takes over everything the owner entered. */
	void update(BookInput input, Category category) {
		this.title = Text.clean(input.title());
		this.author = Text.clean(input.author());
		this.category = category;
		this.condition = input.condition();
		this.conditionNotes = Text.clean(input.conditionNotes());
		this.price = input.price();
		this.quantity = input.quantity();
		this.visible = input.visible();
		this.publisher = Text.clean(input.publisher());
		this.publishedYear = input.publishedYear();
		this.description = Text.clean(input.description());
		this.searchText = Text.forSearch(title + " " + author);
	}

	/** Takes copies out of stock for an order. The caller has locked the book and checked the quantity. */
	public void reserve(int copies) {
		quantity -= copies;
	}

	/** Puts copies from a cancelled order back in stock. The caller has locked the book. */
	public void release(int copies) {
		quantity += copies;
	}

	public Long getId() {
		return id;
	}

	public String getTitle() {
		return title;
	}

	public String getAuthor() {
		return author;
	}

	public Category getCategory() {
		return category;
	}

	public BookCondition getCondition() {
		return condition;
	}

	public String getConditionNotes() {
		return conditionNotes;
	}

	public int getPrice() {
		return price;
	}

	public int getQuantity() {
		return quantity;
	}

	public boolean isVisible() {
		return visible;
	}

	public String getPublisher() {
		return publisher;
	}

	public Integer getPublishedYear() {
		return publishedYear;
	}

	public String getDescription() {
		return description;
	}
}
