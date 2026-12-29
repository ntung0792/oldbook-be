package com.oldbook.catalog;

/**
 * What the AI assistant may know about a book that can be bought now.
 *
 * @param notes about the condition, can be missing
 * @param publisher can be missing
 * @param year can be missing
 * @param description only the beginning, can be missing
 */
public record BookForSale(long id, String title, String author, String category, BookCondition condition, String notes,
		int price, int quantity, String publisher, Integer year, String description) {
}
