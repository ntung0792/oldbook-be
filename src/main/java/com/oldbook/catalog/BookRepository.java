package com.oldbook.catalog;

import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface BookRepository extends JpaRepository<Book, Long> {

	@Query("select b from Book b where b.searchText like :pattern escape '!'")
	Page<Book> search(String pattern, Pageable page);

	/** Other changes to this book, such as a new order, wait until the transaction ends. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select b from Book b where b.id = :id")
	Optional<Book> findAndLock(long id);

	/** Changes nothing else, so an order that arrives at the same moment keeps its effect on the quantity. */
	@Modifying
	@Query("update Book b set b.visible = :visible where b.id = :id")
	int setVisible(long id, boolean visible);
}
