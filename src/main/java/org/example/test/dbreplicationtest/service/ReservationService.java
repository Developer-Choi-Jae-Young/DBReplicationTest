package org.example.test.dbreplicationtest.service;

import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.example.test.dbreplicationtest.dto.ReservationRequest;
import org.example.test.dbreplicationtest.dto.ReservationResponse;
import org.example.test.dbreplicationtest.entity.Movie;
import org.example.test.dbreplicationtest.entity.Reservation;
import org.example.test.dbreplicationtest.entity.User;
import org.example.test.dbreplicationtest.repository.MovieRepository;
import org.example.test.dbreplicationtest.repository.ReservationRepository;
import org.example.test.dbreplicationtest.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class ReservationService {
    private final ReservationRepository reservationRepository;
    private final UserRepository userRepository;
    private final MovieRepository movieRepository;

    @Transactional(readOnly = true)
    public long count() {
        return reservationRepository.count();
    }

    @Transactional(readOnly = true)
    public List<Object[]> fullScan() {
        return reservationRepository.fullScan();
    }

    @Transactional
    public ReservationResponse create(ReservationRequest request) {
        User user = requireUser(request.userId());
        Movie movie = requireMovie(request.movieId());
        Reservation reservation = reservationRepository.save(new Reservation(user, movie));
        return new ReservationResponse(reservation.getId(), request.userId(), request.movieId());
    }

    @Transactional
    public ReservationResponse update(long reservationId, ReservationRequest request) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Reservation not found: " + reservationId));
        reservation.update(requireUser(request.userId()), requireMovie(request.movieId()));
        return new ReservationResponse(reservationId, request.userId(), request.movieId());
    }

    @Transactional
    public void delete(long reservationId) {
        if (!reservationRepository.existsById(reservationId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Reservation not found: " + reservationId);
        }
        reservationRepository.deleteById(reservationId);
    }

    private User requireUser(long userId) {
        if (userId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "userId must be positive");
        }
        return userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "User not found: " + userId));
    }

    private Movie requireMovie(long movieId) {
        if (movieId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "movieId must be positive");
        }
        return movieRepository.findById(movieId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Movie not found: " + movieId));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void saveBatch(List<ReservationRequest> requests) {
        List<Reservation> reservations = requests.stream()
                .map(request -> new Reservation(userRepository.getReferenceById(request.userId()),
                        movieRepository.getReferenceById(request.movieId())))
                .toList();
        reservationRepository.saveAll(reservations);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void withSeedLock(Runnable seed) {
        // Keep the session lock while each batch commits in its own transaction.
        if (!Integer.valueOf(1).equals(reservationRepository.acquireSeedLock())) {
            throw new IllegalStateException("Another instance is initializing the seed data");
        }
        try {
            seed.run();
        } finally {
            reservationRepository.releaseSeedLock();
        }
    }
}
