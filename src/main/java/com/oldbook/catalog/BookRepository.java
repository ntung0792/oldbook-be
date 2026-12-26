package com.oldbook.catalog;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface BookRepository extends JpaRepository<Book, Long>, JpaSpecificationExecutor<Book> {

	@Override
	@EntityGraph(attributePaths = "category")
	Page<Book> findAll(Specification<Book> filter, Pageable page);

	/** The chatbot may try the book again at once, because its text is new. */
	@Modifying
	@Query(value = "update book set embed_attempts = 0, embed_after = null where id = :id", nativeQuery = true)
	void forgetRefusals(long id);
}
