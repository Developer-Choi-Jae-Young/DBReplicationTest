package org.example.test.dbreplicationtest.entity;

import jakarta.persistence.*;
import lombok.Getter;

@Entity
@Getter
public class Movie {
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    private String name;
    @ManyToOne
    @JoinColumn(name = "category_id")
    private Category category;

    protected Movie() {
    }

    public Movie(Category category, String name) {
        this.category = category;
        this.name = name;
    }
}
