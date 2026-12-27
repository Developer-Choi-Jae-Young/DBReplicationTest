package org.example.test.dbreplicationtest.entity;

import jakarta.persistence.*;
import lombok.Getter;

@Entity
public class Reservation {
    @Getter
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "movie_id")
    private Long movieId;

    protected Reservation() {
    }

    public Reservation(User user, Movie movie) {
        this.userId = user.getId();
        this.movieId = movie.getId();
    }

    public void update(User user, Movie movie) {
        this.userId = user.getId();
        this.movieId = movie.getId();
    }
}
