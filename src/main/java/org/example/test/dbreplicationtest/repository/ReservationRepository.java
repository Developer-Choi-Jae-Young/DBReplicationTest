package org.example.test.dbreplicationtest.repository;

import java.util.List;
import org.example.test.dbreplicationtest.entity.Reservation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ReservationRepository extends JpaRepository<Reservation, Long> {
    String SEED_LOCK = "CONCAT('db-replication-seed:', MD5(DATABASE()))";

    // Full-scan baseline with a correlated NOT EXISTS and OR predicate.
    @Query(value = """
            SELECT r.id, r.user_id, r.movie_id
            FROM reservation AS r
            JOIN `user` AS u ON u.id = r.user_id
            WHERE NOT EXISTS (
                SELECT 1
                FROM reservation AS r2
                WHERE r2.id <> r.id
                  AND (
                      r2.user_id = r.user_id
                      OR r2.movie_id = r.movie_id
                  )
            )
            LIMIT 10
            """, nativeQuery = true)
    List<Object[]> fullScan();

    @Query(value = "SELECT GET_LOCK(" + SEED_LOCK + ", 25)", nativeQuery = true)
    Integer acquireSeedLock();

    @Query(value = "SELECT RELEASE_LOCK(" + SEED_LOCK + ")", nativeQuery = true)
    Integer releaseSeedLock();
}
