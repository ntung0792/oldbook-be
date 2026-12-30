package com.oldbook.knowledge;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How much the search finds for one question. It never depends on the number of books.
 *
 * @param books the most books
 */
@ConfigurationProperties("search")
record SearchProperties(int books) {
}
