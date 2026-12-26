package org.example.test.dbreplicationtest.controller;

import java.util.List;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.example.test.dbreplicationtest.dto.ReservationRequest;
import org.example.test.dbreplicationtest.dto.ReservationResponse;
import org.example.test.dbreplicationtest.service.ReservationService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class TestController {
    private final ReservationService reservationService;

    @GetMapping("/api/reservations/full-scan")
    public ResponseEntity<List<Object[]>> fullScanReservations() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(reservationService.fullScan());
    }

    @PostMapping("/api/reservations")
    public ResponseEntity<ReservationResponse> createReservation(
            @RequestBody ReservationRequest request) {
        ReservationResponse created = reservationService.create(request);
        return ResponseEntity.created(URI.create("/api/reservations/" + created.reservationId()))
                .body(created);
    }

    @PutMapping("/api/reservations/{reservationId}")
    public ResponseEntity<ReservationResponse> updateReservation(
            @PathVariable long reservationId,
            @RequestBody ReservationRequest request) {
        return ResponseEntity.ok(reservationService.update(reservationId, request));
    }

    @DeleteMapping("/api/reservations/{reservationId}")
    public ResponseEntity<Void> deleteReservation(@PathVariable long reservationId) {
        reservationService.delete(reservationId);
        return ResponseEntity.noContent().build();
    }
}
