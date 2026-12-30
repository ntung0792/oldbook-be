package com.oldbook.catalog;

/** Announced in the transaction that adds or changes a book. */
public record BookSaved(long bookId) {
}
