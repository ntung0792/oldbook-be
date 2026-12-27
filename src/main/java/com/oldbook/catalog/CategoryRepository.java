package com.oldbook.catalog;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface CategoryRepository extends JpaRepository<Category, Long> {

	/** Counts all books, including hidden and sold-out ones. */
	@Query("""
			select new com.oldbook.catalog.CategoryWithCount(c.id, c.name, count(b))
			from Category c left join Book b on b.category = c
			group by c.id, c.name
			""")
	List<CategoryWithCount> findAllWithCount();

	/** Only categories with a book that customers can buy now, and only those books are counted. */
	@Query("""
			select new com.oldbook.catalog.CategoryWithCount(c.id, c.name, count(b))
			from Book b join b.category c
			where b.visible and b.quantity > 0
			group by c.id, c.name
			""")
	List<CategoryWithCount> findAvailableWithCount();
}
