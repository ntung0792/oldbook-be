package com.oldbook.catalog;

import java.util.List;

import com.oldbook.catalog.CategoryController.CategoryWithCount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface CategoryRepository extends JpaRepository<Category, Long> {

	/** Counts all books, including hidden and sold-out ones. */
	@Query("""
			select new com.oldbook.catalog.CategoryController$CategoryWithCount(c.id, c.name, count(b))
			from Category c left join Book b on b.category = c
			group by c.id, c.name
			""")
	List<CategoryWithCount> findAllWithCount();
}
