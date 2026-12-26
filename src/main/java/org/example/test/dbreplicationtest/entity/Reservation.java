package org.example.test.dbreplicationtest.entity;

import jakarta.persistence.*;

@Entity
@Table(indexes = {
        @Index(name = "idx_reservation_user_id", columnList = "user_id"),
        @Index(name = "idx_reservation_movie_id", columnList = "movie_id")
})
public class Reservation {
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;

    @ManyToOne
    @JoinColumn(name = "user_id")
    private User user;

    @ManyToOne
    @JoinColumn(name = "movie_id")
    private Movie movie;

    protected Reservation() {
    }

    public Reservation(User user, Movie movie) {
        this.user = user;
        this.movie = movie;
    }

    public void update(User user, Movie movie) {
        this.user = user;
        this.movie = movie;
    }

    public Long getId() {
        return id;
    }
}
