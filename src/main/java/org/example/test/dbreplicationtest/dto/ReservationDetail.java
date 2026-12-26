package org.example.test.dbreplicationtest.dto;

import java.time.LocalDateTime;
import tools.jackson.databind.annotation.JsonSerialize;

@JsonSerialize(as = ReservationDetail.class)
public interface ReservationDetail {
    Long getReservationId();
    Long getReservationUserId();
    Long getReservationMovieId();

    Long getUserId();
    String getUserName();
    Integer getUserAge();
    String getUserPhone();
    LocalDateTime getUserCreateTime();

    Long getMovieId();
    Long getMovieCategoryId();

    Long getCategoryId();
    String getCategoryName();
    String getCategoryDescription();
}
