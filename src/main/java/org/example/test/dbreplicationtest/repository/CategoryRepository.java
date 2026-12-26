package org.example.test.dbreplicationtest.repository;

import java.util.List;
import org.example.test.dbreplicationtest.entity.Category;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CategoryRepository extends JpaRepository<Category, Long> {
    @Query("select c.id from Category c order by c.id")
    List<Long> findIds(Pageable pageable);
}
