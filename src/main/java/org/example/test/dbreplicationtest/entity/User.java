package org.example.test.dbreplicationtest.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import lombok.Getter;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Entity
@Getter
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    private String name;
    private int age;
    private String phone;
    @Column(name = "create_time")
    private LocalDateTime createTime;

    protected User() {
    }

    public User(String name, int age, String phone) {
        this(name, age, phone, LocalDateTime.now(ZoneOffset.UTC));
    }

    public User(String name, int age, String phone, LocalDateTime createTime) {
        this.name = name;
        this.age = age;
        this.phone = phone;
        this.createTime = createTime;
    }
}
