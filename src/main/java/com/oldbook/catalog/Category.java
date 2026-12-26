package com.oldbook.catalog;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

/** Fixed list, changed only by a database script. */
@Entity
public class Category {

	@Id
	private Long id;
	private String name;
	private String slug;
	private int position;

	protected Category() {
	}

	public Long getId() {
		return id;
	}

	public String getName() {
		return name;
	}

	public String getSlug() {
		return slug;
	}
}
