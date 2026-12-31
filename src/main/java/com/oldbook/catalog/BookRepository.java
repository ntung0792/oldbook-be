package com.oldbook.catalog;

import java.util.Collection;
import java.util.List;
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

	@Query("select b.id from Book b where b.searchText like :pattern escape '!'")
	List<Long> findIds(String pattern);

	/** Books that customers can buy now. */
	@Query("""
			select b from Book b
			where b.visible and b.quantity > 0
			  and b.searchText like :pattern escape '!'
			  and (:anyCategory = true or b.category.id in :categories)
			  and b.condition in :conditions
			  and b.price between :minPrice and :maxPrice
			""")
	Page<Book> searchAvailable(String pattern, boolean anyCategory, Collection<Long> categories,
			Collection<BookCondition> conditions, int minPrice, int maxPrice, Pageable page);

	/** Those of these books that can be bought now, with only the beginning of long texts. */
	@Query("""
			select new com.oldbook.catalog.BookForSale(b.id, b.title, b.author, b.category.name, b.condition,
			       substring(b.conditionNotes, 1, 300), b.price, b.quantity, b.publisher, b.publishedYear,
			       substring(b.description, 1, 300))
			from Book b
			where b.id in :ids and b.visible and b.quantity > 0
			""")
	List<BookForSale> findForSale(Collection<Long> ids);

	@Query("select count(b) from Book b where b.visible and b.quantity > 0")
	int countForSale();

	Optional<Book> findByIdAndVisibleTrue(long id);

	List<Book> findByIdInAndVisibleTrue(Collection<Long> ids);

	/** Other changes to this book, such as a new order, wait until the transaction ends. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select b from Book b where b.id = :id")
	Optional<Book> findAndLock(long id);

	/** Always locks in the same order, so two orders never wait for each other's books. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select b from Book b where b.id in :ids order by b.id")
	List<Book> findAndLockAll(Collection<Long> ids);

	/** Changes nothing else, so an order that arrives at the same moment keeps its effect on the quantity. */
	@Modifying
	@Query("update Book b set b.visible = :visible where b.id = :id")
	int setVisible(long id, boolean visible);
}
