package org.example.test.dbreplicationtest.repository;

import java.time.LocalDateTime;
import java.util.List;
import org.example.test.dbreplicationtest.entity.User;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, Long> {
    @Query("select u.id from User u order by u.id")
    List<Long> findIds(Pageable pageable);

    @Modifying
    @Query(value = """
            UPDATE `user`
            SET create_time = TIMESTAMPADD(SECOND, FLOOR(RAND() * :windowSeconds), :windowStart)
            WHERE create_time IS NULL
            """, nativeQuery = true)
    int populateMissingCreateTimes(@Param("windowStart") LocalDateTime windowStart,
                                   @Param("windowSeconds") long windowSeconds);
}
