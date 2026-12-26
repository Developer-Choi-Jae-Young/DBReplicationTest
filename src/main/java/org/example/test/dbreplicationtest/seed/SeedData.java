package org.example.test.dbreplicationtest.seed;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.Consumer;
import java.util.function.LongFunction;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.test.dbreplicationtest.dto.ReservationRequest;
import org.example.test.dbreplicationtest.entity.Category;
import org.example.test.dbreplicationtest.entity.User;
import org.example.test.dbreplicationtest.service.CategoryService;
import org.example.test.dbreplicationtest.service.MovieService;
import org.example.test.dbreplicationtest.service.ReservationService;
import org.example.test.dbreplicationtest.service.UserService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "db.seed.enabled", havingValue = "true", matchIfMissing = true)
public class SeedData implements CommandLineRunner {
    private static final int CATEGORY_TARGET = 100;
    private static final int MOVIE_TARGET = 20_0000;
    private static final int USER_TARGET = 100_000;
    private static final int BATCH_SIZE = 1_000;
    private static final long USER_CREATE_TIME_WINDOW_SECONDS = Duration.ofDays(365).toSeconds();

    private final CategoryService categoryService;
    private final UserService userService;
    private final MovieService movieService;
    private final ReservationService reservationService;

    @Value("${db.seed.reservations:100000}")
    private int reservationTarget;

    @Override
    public void run(String... args) {
        if (reservationTarget < 0) {
            throw new IllegalArgumentException("db.seed.reservations must be zero or greater");
        }

        reservationService.withSeedLock(this::seed);
        log.info("Seed data ready: category target={}, movie target={}, user target={}, reservation target={}",
                CATEGORY_TARGET, MOVIE_TARGET, USER_TARGET, reservationTarget);
    }

    private void seed() {
        fill("Category", categoryService.count(), CATEGORY_TARGET,
                index -> new Category("Seed category " + index, "Generated for database load testing"),
                categoryService::saveBatch);

        LocalDateTime userCreateTimeStart = LocalDateTime.now(ZoneOffset.UTC).withNano(0)
                .minusSeconds(USER_CREATE_TIME_WINDOW_SECONDS);
        int updatedUsers = userService.populateMissingCreateTimes(userCreateTimeStart, USER_CREATE_TIME_WINDOW_SECONDS);
        if (updatedUsers > 0) {
            log.info("Populated missing create times for {} users", updatedUsers);
        }
        SplittableRandom userCreateTimes = new SplittableRandom();
        fill("User", userService.count(), USER_TARGET,
                index -> new User("Seed user " + index, 18 + (int) (index % 63), "555" + (10_000_000L + index),
                        userCreateTimeStart.plusSeconds(userCreateTimes.nextLong(USER_CREATE_TIME_WINDOW_SECONDS))),
                userService::saveBatch);

        long movieCount = movieService.count();
        if (movieCount < MOVIE_TARGET) {
            List<Long> categoryIds = categoryService.findIds(CATEGORY_TARGET);
            fill("Movie", movieCount, MOVIE_TARGET,
                    index -> categoryIds.get((int) ((index - 1) % categoryIds.size())),
                    movieService::saveBatch);
        }

        long reservationCount = reservationService.count();
        if (reservationCount < reservationTarget) {
            List<Long> userIds = userService.findIds(USER_TARGET);
            List<Long> movieIds = movieService.findIds(MOVIE_TARGET);
            SplittableRandom random = new SplittableRandom(100L + reservationCount);
            fill("Reservation", reservationCount, reservationTarget,
                    index -> new ReservationRequest(userIds.get(random.nextInt(userIds.size())),
                            movieIds.get(random.nextInt(movieIds.size()))),
                    reservationService::saveBatch);
        }
    }

    private <T> void fill(String name, long currentCount, int target, LongFunction<T> create,
                          Consumer<List<T>> saveBatch) {
        if (currentCount >= target) {
            return;
        }
        log.info("Seeding {}: {} existing, {} target", name, currentCount, target);

        for (long start = currentCount; start < target; start += BATCH_SIZE) {
            long end = Math.min(start + BATCH_SIZE, target);
            List<T> batch = new ArrayList<>((int) (end - start));
            for (long index = start + 1; index <= end; index++) {
                batch.add(create.apply(index));
            }
            saveBatch.accept(batch);
        }
    }
}
