package com.lumem.hgest.controllers;

import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.shift.ShiftDTO;
import com.lumem.hgest.repository.ShiftRepository;
import com.lumem.hgest.storage.PhotoStorage;
import jakarta.transaction.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

@RestController
@RequestMapping("api/shift")
@Transactional
public class ShiftController {

    private static final Duration PHOTO_LINK_TTL = Duration.ofMinutes(15);

    private final ShiftRepository shiftRepository;
    private final PhotoStorage photoStorage;

    public ShiftController(ShiftRepository shiftRepository, PhotoStorage photoStorage) {
        this.shiftRepository = shiftRepository;
        this.photoStorage = photoStorage;
    }

    @GetMapping("/{id}/photo")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public ResponseEntity<?> getPhoto(@PathVariable Long id) {

        Shift shift = shiftRepository.findById(id).orElse(null);

        if (shift == null)
            return ResponseEntity.status(400).body("no such shift found");

        if (shift.getImageSource() == null)
            return ResponseEntity.notFound().build();

        if (!photoStorage.isConfigured())
            return ResponseEntity.status(503).body("photo storage is not configured");

        return ResponseEntity.ok(new PhotoLink(
                photoStorage.presignedGetUrl(shift.getImageSource(), PHOTO_LINK_TTL).toString(),
                Instant.now().plus(PHOTO_LINK_TTL)));
    }

    public record PhotoLink(String url, Instant expiresAt) { }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public ResponseEntity<ShiftDTO> getById(@PathVariable Long id) {

        return shiftRepository.findById(id)
                .map(shift -> ResponseEntity.ok(new ShiftDTO(shift)))
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/user/{userId}")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public Page<ShiftDTO> getByUserInRange(
            @PathVariable Long userId,
            @RequestParam(required = false) LocalDate start,
            @RequestParam(required = false) LocalDate end,
            Pageable pageable) {

        LocalDate[] range = resolveRange(start, end);

        return shiftRepository
                .findByStoredUserIdAndOpenDateBetween(
                        userId,
                        range[0],
                        range[1],
                        pageable
                )
                .map(ShiftDTO::new);
    }

    @GetMapping("/user/{userId}/total")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public ResponseEntity<Long> getTotalTimeByUser(
            @PathVariable Long userId,
            @RequestParam(required = false) LocalDate start,
            @RequestParam(required = false) LocalDate end) {

        LocalDate[] range = resolveRange(start, end);

        Long total = shiftRepository
                .sumTotalMinutesByUserInRange(
                        userId,
                        range[0],
                        range[1]
                );

        return ResponseEntity.ok(total);
    }

    @GetMapping("/service/{serviceId}")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public Page<ShiftDTO> getByServiceInRange(
            @PathVariable Long serviceId,
            @RequestParam(required = false) LocalDate start,
            @RequestParam(required = false) LocalDate end,
            Pageable pageable) {

        LocalDate[] range = resolveRange(start, end);

        return shiftRepository
                .findByServiceIdAndOpenDateBetween(
                        serviceId,
                        range[0],
                        range[1],
                        pageable
                )
                .map(ShiftDTO::new);
    }

    private LocalDate[] resolveRange(LocalDate start, LocalDate end) {

        LocalDate today = LocalDate.now();

        if (end == null)
            end = today;

        if (start == null)
            start = end.minusMonths(1);

        return new LocalDate[]{start, end};
    }

}
