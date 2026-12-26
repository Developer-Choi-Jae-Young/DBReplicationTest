package org.example.test.dbreplicationtest.repository;

import java.util.List;
import org.example.test.dbreplicationtest.entity.Movie;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface MovieRepository extends JpaRepository<Movie, Long> {
    @Query("select m.id from Movie m order by m.id")
    List<Long> findIds(Pageable pageable);
}
