package com.lumem.hgest.controllers;

import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.shift.ShiftDescription;
import com.lumem.hgest.model.shift.ShiftFilter;
import com.lumem.hgest.model.shift.ShiftPhoto;
import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.repository.ServiceCompletionRequestRepository;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.ShiftRepository;
import com.lumem.hgest.repository.ShiftTotals;
import com.lumem.hgest.repository.TaskRepository;
import com.lumem.hgest.repository.spec.DateRange;
import com.lumem.hgest.repository.spec.ShiftSpecifications;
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
    private final ShiftTotals shiftTotals;

    public ShiftController(ShiftRepository shiftRepository, ServiceRepository serviceRepository, TaskRepository taskRepository, ServiceCompletionRequestRepository completionRequestRepository, PhotoStorage photoStorage, ShiftTotals shiftTotals) {
        this.shiftRepository = shiftRepository;
        this.serviceRepository = serviceRepository;
        this.taskRepository = taskRepository;
        this.completionRequestRepository = completionRequestRepository;
        this.photoStorage = photoStorage;
        this.shiftTotals = shiftTotals;
    }

    @GetMapping("/{id}/photo")
    public List<PhotoLink> getPhotos(@PathVariable Long id) {

        Shift shift = find(id);

        if (shift.getPhotos().isEmpty())
            return List.of();

        if (!photoStorage.isConfigured())
            throw new ApiException(ErrorCode.PHOTO_STORAGE_UNAVAILABLE);

        Instant expiresAt = Instant.now().plus(PHOTO_LINK_TTL);

        return shift.getPhotos().stream()
                .map(photo -> new PhotoLink(
                        photo.getId(),
                        photoStorage.presignedGetUrl(photo.getStorageKey(), PHOTO_LINK_TTL).toString(),
                        expiresAt))
                .toList();
    }

    @DeleteMapping("/{id}/photo/{photoId}")
    public ResponseEntity<?> deletePhoto(@PathVariable Long id, @PathVariable long photoId) {

        Shift shift = find(id);
        ShiftPhoto photo = shift.getPhotos().stream()
                .filter(candidate -> candidate.getId() == photoId)
                .findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.PHOTO_NOT_FOUND));

        shift.getPhotos().remove(photo);

        AfterCommit.run(() -> photoStorage.deleteQuietly(photo.getStorageKey()));

        return ResponseEntity.noContent().build();
    }

    public record PhotoLink(long id, String url, Instant expiresAt) { }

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
        List<String> photos = shift.getPhotos().stream().map(ShiftPhoto::getStorageKey).toList();

        completionRequestRepository.deleteByShiftId(shift.getId());

        List<Task> tasks = taskRepository.findByCompletionShiftId(shift.getId());
        for (Task task : tasks) {
            task.setDone(false);
            task.setCompletionShift(null);
        }
        taskRepository.saveAll(tasks);
        shift.getCompletedTasks().clear();

        shiftRepository.delete(shift);

        AfterCommit.run(() -> photos.forEach(photoStorage::deleteQuietly));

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

    @GetMapping("")
    public Page<ShiftDescription> list(ShiftFilter filter, Pageable pageable) {

        if (Boolean.FALSE.equals(filter.closed()) && filter.serviceId() != null
                && !serviceRepository.existsById(filter.serviceId()))
            throw new ApiException(ErrorCode.SERVICE_NOT_FOUND);

        return shiftRepository
                .findAll(ShiftSpecifications.matching(filter)
                        .and(ShiftSpecifications.lastMonthByDefault(filter)), pageable)
                .map(ShiftDescription::new);
    }

    @GetMapping("/total")
    public long total(ShiftFilter filter) {

        return shiftTotals.minutes(ShiftSpecifications.matching(filter)
                .and(ShiftSpecifications.lastMonthByDefault(filter)));
    }

    @GetMapping("/user/{userId}/total")
    public Long getTotalTimeByUser(
            @PathVariable Long userId,
            @RequestParam(required = false) LocalDate start,
            @RequestParam(required = false) LocalDate end) {

        DateRange range = DateRange.lastMonthByDefault(start, end);

        return shiftRepository.sumTotalMinutesByUserInRange(userId, range.start(), range.end());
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

        DateRange range = DateRange.lastMonthByDefault(start, end);

        return shiftRepository.sumTotalMinutesByServiceInRange(serviceId, range.start(), range.end());
    }

    private Shift find(Long id) {
        return shiftRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.SHIFT_NOT_FOUND));
    }

    private static String blankToNull(String s) {
        return s.isBlank() ? null : s.trim();
    }

}
