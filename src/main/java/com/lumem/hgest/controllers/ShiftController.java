package com.lumem.hgest.controllers;

import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.shift.ShiftDescription;
import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.repository.ServiceCompletionRequestRepository;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.ShiftRepository;
import com.lumem.hgest.repository.TaskRepository;
import com.lumem.hgest.storage.PhotoStorage;
import com.lumem.hgest.web.AfterCommit;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import jakarta.annotation.Nullable;
import jakarta.transaction.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

@RestController
@RequestMapping("api/shift")
@Transactional
@PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
public class ShiftController {

    private static final Duration PHOTO_LINK_TTL = Duration.ofMinutes(15);

    private final ShiftRepository shiftRepository;
    private final ServiceRepository serviceRepository;
    private final TaskRepository taskRepository;
    private final ServiceCompletionRequestRepository completionRequestRepository;
    private final PhotoStorage photoStorage;

    public ShiftController(ShiftRepository shiftRepository, ServiceRepository serviceRepository, TaskRepository taskRepository, ServiceCompletionRequestRepository completionRequestRepository, PhotoStorage photoStorage) {
        this.shiftRepository = shiftRepository;
        this.serviceRepository = serviceRepository;
        this.taskRepository = taskRepository;
        this.completionRequestRepository = completionRequestRepository;
        this.photoStorage = photoStorage;
    }

    @GetMapping("/{id}/photo")
    public PhotoLink getPhoto(@PathVariable Long id) {

        Shift shift = find(id);

        if (shift.getImageSource() == null)
            throw new ApiException(ErrorCode.PHOTO_NOT_FOUND);

        if (!photoStorage.isConfigured())
            throw new ApiException(ErrorCode.PHOTO_STORAGE_UNAVAILABLE);

        return new PhotoLink(
                photoStorage.presignedGetUrl(shift.getImageSource(), PHOTO_LINK_TTL).toString(),
                Instant.now().plus(PHOTO_LINK_TTL));
    }

    @DeleteMapping("/{id}/photo")
    public ResponseEntity<?> deletePhoto(@PathVariable Long id) {

        Shift shift = find(id);
        String key = shift.getImageSource();

        if (key == null)
            throw new ApiException(ErrorCode.PHOTO_NOT_FOUND);

        shift.setImageSource(null);
        shiftRepository.save(shift);

        AfterCommit.run(() -> photoStorage.deleteQuietly(key));

        return ResponseEntity.noContent().build();
    }

    public record PhotoLink(String url, Instant expiresAt) { }

    @GetMapping("/{id:\\d+}")
    public ShiftDescription getById(@PathVariable Long id) {

        return new ShiftDescription(find(id));
    }

    @PostMapping("/update/{id}")
    public ShiftDescription update(@PathVariable Long id, @RequestBody UpdateShiftRequest request) {

        Shift shift = find(id);

        if (request.openDate() != null) shift.setOpenDate(request.openDate());
        if (request.openTime() != null) shift.setOpenTime(request.openTime());
        if (request.segment() != null) shift.setSegment(blankToNull(request.segment()));
        if (request.description() != null) shift.setDescription(blankToNull(request.description()));

        if (!shift.isClosed() && (request.closeDate() != null || request.closeTime() != null)) {

            if (request.closeDate() == null || request.closeTime() == null)
                throw new ApiException(ErrorCode.REQUIRED_FIELDS, "closing a shift needs both closeDate and closeTime");

            shift.setClosed(true);
            shift.setRegisteredClosing(Instant.now());
        }

        if (request.closeDate() != null) shift.setCloseDate(request.closeDate());
        if (request.closeTime() != null) shift.setCloseTime(request.closeTime());

        if (shift.isClosed()) {
            shift.setTotalMinutes(ChronoUnit.MINUTES.between(
                    LocalDateTime.of(shift.getOpenDate(), shift.getOpenTime()),
                    LocalDateTime.of(shift.getCloseDate(), shift.getCloseTime())));
        }

        return new ShiftDescription(shiftRepository.save(shift));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable Long id) {

        Shift shift = find(id);
        String photo = shift.getImageSource();

        completionRequestRepository.deleteByShiftId(shift.getId());

        List<Task> tasks = taskRepository.findByCompletionShiftId(shift.getId());
        for (Task task : tasks) {
            task.setDone(false);
            task.setCompletionShift(null);
        }
        taskRepository.saveAll(tasks);
        shift.getCompletedTasks().clear();

        shiftRepository.delete(shift);

        if (photo != null)
            AfterCommit.run(() -> photoStorage.deleteQuietly(photo));

        return ResponseEntity.noContent().build();
    }

    public record UpdateShiftRequest(
            @Nullable LocalDate openDate,
            @Nullable LocalTime openTime,
            @Nullable LocalDate closeDate,
            @Nullable LocalTime closeTime,
            @Nullable String segment,
            @Nullable String description
    ) { }

    @GetMapping("/user/{userId}")
    public Page<ShiftDescription> getByUserInRange(
            @PathVariable Long userId,
            @RequestParam(required = false) LocalDate start,
            @RequestParam(required = false) LocalDate end,
            Pageable pageable) {

        LocalDate[] range = resolveRange(start, end);

        return shiftRepository
                .findByStoredUserIdAndOpenDateBetween(userId, range[0], range[1], pageable)
                .map(ShiftDescription::new);
    }

    @GetMapping("/user/{userId}/total")
    public Long getTotalTimeByUser(
            @PathVariable Long userId,
            @RequestParam(required = false) LocalDate start,
            @RequestParam(required = false) LocalDate end) {

        LocalDate[] range = resolveRange(start, end);

        return shiftRepository.sumTotalMinutesByUserInRange(userId, range[0], range[1]);
    }

    @GetMapping("/service/{serviceId}")
    public Page<ShiftDescription> getByServiceInRange(
            @PathVariable Long serviceId,
            @RequestParam(required = false) LocalDate start,
            @RequestParam(required = false) LocalDate end,
            Pageable pageable) {

        LocalDate[] range = resolveRange(start, end);

        return shiftRepository
                .findByServiceIdAndOpenDateBetween(serviceId, range[0], range[1], pageable)
                .map(ShiftDescription::new);
    }

    @GetMapping("/service/{serviceId}/open")
    public List<ShiftDescription> getOpenByService(@PathVariable Long serviceId) {

        if (!serviceRepository.existsById(serviceId))
            throw new ApiException(ErrorCode.SERVICE_NOT_FOUND);

        return shiftRepository.findByServiceIdAndClosedFalseOrderByIdAsc(serviceId).stream()
                .map(ShiftDescription::new)
                .toList();
    }

    @GetMapping("/service/{serviceId}/total")
    public Long getTotalTimeByService(
            @PathVariable Long serviceId,
            @RequestParam(required = false) LocalDate start,
            @RequestParam(required = false) LocalDate end) {

        if (!serviceRepository.existsById(serviceId))
            throw new ApiException(ErrorCode.SERVICE_NOT_FOUND);

        if (start == null && end == null)
            return shiftRepository.sumTotalMinutesByService(serviceId);

        LocalDate[] range = resolveRange(start, end);

        return shiftRepository.sumTotalMinutesByServiceInRange(serviceId, range[0], range[1]);
    }

    private Shift find(Long id) {
        return shiftRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.SHIFT_NOT_FOUND));
    }

    private static String blankToNull(String s) {
        return s.isBlank() ? null : s.trim();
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
