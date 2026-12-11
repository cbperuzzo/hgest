package com.lumem.hgest.controllers;

import com.lumem.hgest.model.completion.CompletionStatus;
import com.lumem.hgest.model.completion.ServiceCompletionRequest;
import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.shift.ShiftDescription;
import com.lumem.hgest.model.user.StoredUser;
import com.lumem.hgest.security.SecurityUser;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.ShiftRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.repository.ServiceCompletionRequestRepository;
import com.lumem.hgest.storage.PhotoStorage;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import jakarta.annotation.Nullable;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("api/shift/self")
@Transactional
public class SelfShiftController {

    private static final Logger log = LoggerFactory.getLogger(SelfShiftController.class);

    private static final long MAX_PHOTO_BYTES = 10L * 1024 * 1024;
    private static final Map<String, String> PHOTO_TYPES = Map.of(
            "image/jpeg", "jpg",
            "image/png", "png",
            "image/webp", "webp",
            "image/heic", "heic",
            "image/heif", "heif"
    );

    private final ServiceRepository serviceRepository;
    private final StoredUserRepository storedUserRepository;
    private final ShiftRepository shiftRepository;
    private final ServiceCompletionRequestRepository completionRequestRepository;
    private final PhotoStorage photoStorage;

    public SelfShiftController(ServiceRepository serviceRepository, StoredUserRepository storedUserRepository, ShiftRepository shiftRepository, ServiceCompletionRequestRepository completionRequestRepository, PhotoStorage photoStorage) {

        this.shiftRepository = shiftRepository;
        this.serviceRepository = serviceRepository;
        this.storedUserRepository = storedUserRepository;
        this.completionRequestRepository = completionRequestRepository;
        this.photoStorage = photoStorage;
    }

    @PostMapping("/open")
    public ShiftDescription openShift(@Valid @RequestBody OpenShiftRequest request, @AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();
        StoredUser userRef = storedUserRepository.getReferenceById(userId);

        if (!shiftRepository.hasNoOpenShifts(userId))
            throw new ApiException(ErrorCode.SHIFT_ALREADY_OPEN);

        Service service = serviceRepository.findById(request.serviceId())
                .orElseThrow(() -> new ApiException(ErrorCode.SERVICE_NOT_FOUND));

        if (!storedUserRepository.existsByIdAndAssignedServicesId(userId, request.serviceId()))
            throw new ApiException(ErrorCode.NOT_ASSIGNED);

        if (service.isClosed())
            throw new ApiException(ErrorCode.SERVICE_CLOSED);

        Shift shift = new Shift();
        shift.setClosed(false);
        shift.setService(service);
        shift.setStoredUser(userRef);
        shift.setOpenDate(request.date());
        shift.setOpenTime(request.time());
        shift.setDescription(request.description());
        shift.setSegment(request.segment());
        shift.setRegisteredOpening(Instant.now());

        return new ShiftDescription(shiftRepository.save(shift));
    }

    @PostMapping("/close/{id}")
    public ResponseEntity<?> closeShift(@PathVariable("id") long id, @Valid @RequestBody CloseShiftRequest request, @AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();

        Shift shift = shiftRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.SHIFT_NOT_FOUND));

        if (shift.getStoredUser().getId() != userId)
            throw new ApiException(ErrorCode.SHIFT_NOT_OWNED);

        if (shift.isClosed())
            throw new ApiException(ErrorCode.SHIFT_CLOSED);

        if (Boolean.TRUE.equals(request.requestServiceDone())){
            long serviceId = shift.getService().getId();

            if (shift.getService().isClosed())
                throw new ApiException(ErrorCode.SERVICE_CLOSED);

            if (completionRequestRepository.existsByShiftServiceIdAndStatusIn(
                    serviceId, List.of(CompletionStatus.UNDER_ANALYSIS, CompletionStatus.ACCEPTED)))
                throw new ApiException(ErrorCode.COMPLETION_ALREADY_REQUESTED);
        }

        shift.setClosed(true);

        shift.setCloseDate(request.date());
        shift.setCloseTime(request.time());
        shift.setRegisteredClosing(Instant.now());

        if (request.description() != null && !request.description().isBlank())
            shift.setDescription(request.description());

        LocalDateTime open = LocalDateTime.of(
                shift.getOpenDate(),
                shift.getOpenTime()
        );

        LocalDateTime close = LocalDateTime.of(
                request.date(),
                request.time()
        );

        long timeElapsed = ChronoUnit.MINUTES.between(open, close);
        shift.setTotalMinutes(timeElapsed);

        shiftRepository.save(shift);

        if (Boolean.TRUE.equals(request.requestServiceDone())){
            ServiceCompletionRequest completionRequest = new ServiceCompletionRequest();
            completionRequest.setShift(shift);
            completionRequest.setStatus(CompletionStatus.UNDER_ANALYSIS);
            completionRequest.setRequestedAt(Instant.now());

            completionRequestRepository.save(completionRequest);
        }

        return ResponseEntity.ok().build();
    }

    @GetMapping("/open")
    public ResponseEntity<ShiftDescription> getOpenShift(@AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();

        return shiftRepository.findFirstByStoredUserIdAndClosedFalseOrderByIdDesc(userId)
                .map(shift -> ResponseEntity.ok(new ShiftDescription(shift)))
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("")
    public Page<ShiftDescription> getShifts(@PageableDefault(size = 5) Pageable pageable, @RequestParam(required = false) Boolean closed, @AuthenticationPrincipal SecurityUser caller){

        long id = caller.getId();

        Page<Shift> shifts;

        if (closed == null){
            shifts = shiftRepository.findByStoredUserId(id,pageable);
        }
        else {
            shifts = shiftRepository.findByStoredUserIdAndClosed(id,closed,pageable);
        }

        return shifts.map(ShiftDescription::new);

    }

    @GetMapping("/total")
    public ResponseEntity<Long> getTotalMinutes(@RequestParam LocalDate start, @RequestParam LocalDate end, @AuthenticationPrincipal SecurityUser caller){

        long id = caller.getId();

        return ResponseEntity.ok(shiftRepository.sumTotalMinutesByUserInRange(id, start, end));
    }

    @PostMapping(value = "/{id}/photo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> uploadPhoto(@PathVariable("id") long id, @RequestParam("file") MultipartFile file, @AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();

        if (!photoStorage.isConfigured())
            throw new ApiException(ErrorCode.PHOTO_STORAGE_UNAVAILABLE);

        Shift shift = shiftRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.SHIFT_NOT_FOUND));

        if (shift.getStoredUser().getId() != userId)
            throw new ApiException(ErrorCode.SHIFT_NOT_OWNED);

        if (shift.getImageSource() != null)
            throw new ApiException(ErrorCode.PHOTO_ALREADY_EXISTS);

        if (file.isEmpty())
            throw new ApiException(ErrorCode.PHOTO_EMPTY);

        if (file.getSize() > MAX_PHOTO_BYTES)
            throw new ApiException(ErrorCode.PHOTO_TOO_LARGE);

        String type = file.getContentType() == null ? "" : file.getContentType().split(";")[0].trim().toLowerCase();

        if (!PHOTO_TYPES.containsKey(type))
            throw new ApiException(ErrorCode.PHOTO_TYPE_UNSUPPORTED);

        String key = "shifts/" + id + "/" + UUID.randomUUID() + "." + PHOTO_TYPES.get(type);

        try (InputStream content = file.getInputStream()) {
            photoStorage.put(key, type, content, file.getSize());
        } catch (IOException | RuntimeException e) {
            log.error("storing the photo of shift {} failed", id, e);
            throw new ApiException(ErrorCode.PHOTO_STORE_FAILED);
        }

        shift.setImageSource(key);
        shiftRepository.save(shift);

        return ResponseEntity.ok().build();
    }

    public record OpenShiftRequest(@NotNull long serviceId,@NotNull LocalDate date,@NotNull LocalTime time, String description, String segment) { }

    public record CloseShiftRequest(@NotNull LocalTime time, @NotNull LocalDate date, String description, @Nullable Boolean requestServiceDone) {

    }
}
