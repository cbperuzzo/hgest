package com.lumem.hgest.controllers;

import com.lumem.hgest.model.completion.CompletionStatus;
import com.lumem.hgest.model.completion.ServiceCompletionRequest;
import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.shift.ShiftDescription;
import com.lumem.hgest.model.user.StoredUser;
import com.lumem.hgest.security.SecurityUser;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.ShiftRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.repository.ServiceCompletionRequestRepository;
import com.lumem.hgest.storage.PhotoStorage;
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
    public ResponseEntity<?> openShift(@Valid @RequestBody OpenShiftRequest request, @AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();
        StoredUser userRef = storedUserRepository.getReferenceById(userId);

        if (!shiftRepository.hasNoOpenShifts(userId)){
            return ResponseEntity.status(400).body("this user already has an open shift");
        }

        if (!serviceRepository.existsById(request.serviceId()))
            return ResponseEntity.status(400).body("service not found");

        if (!storedUserRepository.existsByIdAndAssignedServicesId(userId, request.serviceId()))
            return ResponseEntity.status(403).body("this user is not assigned to this service");

        if (serviceRepository.getReferenceById(request.serviceId()).isClosed()){
            return ResponseEntity.status(400).body("already closed");
        }

        Shift shift = new Shift();
        shift.setClosed(false);
        shift.setService(serviceRepository.getReferenceById(request.serviceId));
        shift.setStoredUser(userRef);
        shift.setOpenDate(request.date());
        shift.setOpenTime(request.time());
        shift.setDescription(request.description());
        shift.setSegment(request.segment());
        shift.setRegisteredOpening(Instant.now());

        shiftRepository.save(shift);

        return ResponseEntity.ok().build();
    }

    @PostMapping("/close/{id}")
    public ResponseEntity<?> closeShift(@PathVariable("id") long id, @Valid @RequestBody CloseShiftRequest request, @AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();

        if ( !shiftRepository.existsById(id) )
            return ResponseEntity.status(400).body("no such shift found");

        Shift shift = shiftRepository.getReferenceById(id);

        if (shift.getStoredUser().getId() != userId)
            return ResponseEntity.status(400).body("invalid user");

        if (shift.isClosed())
            return ResponseEntity.status(400).body("already closed");

        
        if (Boolean.TRUE.equals(request.requestServiceDone())){
            long serviceId = shift.getService().getId();

            if (shift.getService().isClosed())
                return ResponseEntity.status(400).body("service already closed");

            
            if (completionRequestRepository.existsByShiftServiceIdAndStatusIn(
                    serviceId, List.of(CompletionStatus.UNDER_ANALYSIS, CompletionStatus.ACCEPTED)))
                return ResponseEntity.status(400).body("service completion already requested");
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
            return ResponseEntity.status(503).body("photo storage is not configured");

        if (!shiftRepository.existsById(id))
            return ResponseEntity.status(400).body("no such shift found");

        Shift shift = shiftRepository.getReferenceById(id);

        if (shift.getStoredUser().getId() != userId)
            return ResponseEntity.status(400).body("invalid user");

        if (shift.isClosed())
            return ResponseEntity.status(400).body("already closed");

        if (shift.getImageSource() != null)
            return ResponseEntity.status(400).body("this shift already has a photo");

        if (file.isEmpty())
            return ResponseEntity.status(400).body("empty photo");

        if (file.getSize() > MAX_PHOTO_BYTES)
            return ResponseEntity.status(400).body("photo larger than " + (MAX_PHOTO_BYTES / (1024 * 1024)) + " MB");

        String type = file.getContentType() == null ? "" : file.getContentType().split(";")[0].trim().toLowerCase();

        if (!PHOTO_TYPES.containsKey(type))
            return ResponseEntity.status(400).body("unsupported image type (jpeg, png, webp or heic)");

        String key = "shifts/" + id + "/" + UUID.randomUUID() + "." + PHOTO_TYPES.get(type);

        try (InputStream content = file.getInputStream()) {
            photoStorage.put(key, type, content, file.getSize());
        } catch (IOException | RuntimeException e) {
            log.error("storing the photo of shift {} failed", id, e);
            return ResponseEntity.status(502).body("could not store the photo, try again");
        }

        shift.setImageSource(key);
        shiftRepository.save(shift);

        return ResponseEntity.ok().build();
    }


    public record OpenShiftRequest(@NotNull long serviceId,@NotNull LocalDate date,@NotNull LocalTime time, String description, String segment) { }

    public record CloseShiftRequest(@NotNull LocalTime time, @NotNull LocalDate date, String description, @Nullable Boolean requestServiceDone) {


    }
}
