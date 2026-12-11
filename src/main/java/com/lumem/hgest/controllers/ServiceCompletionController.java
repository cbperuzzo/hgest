package com.lumem.hgest.controllers;

import com.lumem.hgest.model.completion.CompletionStatus;
import com.lumem.hgest.model.completion.ServiceCompletionRequest;
import com.lumem.hgest.model.completion.ServiceCompletionRequestDTO;
import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.repository.ServiceCompletionRequestRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.security.SecurityUser;
import jakarta.annotation.Nullable;
import jakarta.transaction.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

@RestController
@RequestMapping("api/service/completion")
@Transactional
@PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
public class ServiceCompletionController {

    private final ServiceCompletionRequestRepository completionRequestRepository;
    private final StoredUserRepository storedUserRepository;

    public ServiceCompletionController(ServiceCompletionRequestRepository completionRequestRepository, StoredUserRepository storedUserRepository) {
        this.completionRequestRepository = completionRequestRepository;
        this.storedUserRepository = storedUserRepository;
    }

    @GetMapping("")
    public Page<ServiceCompletionRequestDTO> list(
            @RequestParam(required = false) CompletionStatus status,
            @RequestParam(required = false) Long serviceId,
            @PageableDefault(size = 20, sort = "id", direction = Sort.Direction.DESC) Pageable pageable
    ){

        Page<ServiceCompletionRequest> requests;

        if (serviceId != null && status != null)
            requests = completionRequestRepository.findByShiftServiceIdAndStatus(serviceId, status, pageable);
        else if (serviceId != null)
            requests = completionRequestRepository.findByShiftServiceId(serviceId, pageable);
        else if (status != null)
            requests = completionRequestRepository.findByStatus(status, pageable);
        else
            requests = completionRequestRepository.findAll(pageable);

        return requests.map(ServiceCompletionRequestDTO::new);
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getById(@PathVariable("id") long id){

        return completionRequestRepository.findById(id)
                .<ResponseEntity<?>>map(request -> ResponseEntity.ok(new ServiceCompletionRequestDTO(request)))
                .orElse(ResponseEntity.status(400).body("no such request"));
    }

    @PostMapping("/{id}/accept")
    public ResponseEntity<?> accept(@PathVariable("id") long id, @RequestBody(required = false) ReviewRequest body, @AuthenticationPrincipal SecurityUser caller){

        ServiceCompletionRequest request = completionRequestRepository.findById(id).orElse(null);

        if (request == null)
            return ResponseEntity.status(400).body("no such request");

        if (request.getStatus() != CompletionStatus.UNDER_ANALYSIS)
            return ResponseEntity.status(400).body("already reviewed");

        String note = noteOf(body);

        if (note != null && note.length() > NOTE_MAX)
            return ResponseEntity.status(400).body("note longer than " + NOTE_MAX + " characters");

        Service service = request.getShift().getService();

        if (!service.isClosed()){
            service.setClosed(true);
            service.setCloseDate(LocalDate.now());
            service.setCloseTime(LocalTime.now());
        }

        review(request, CompletionStatus.ACCEPTED, note, caller);

        return ResponseEntity.ok(new ServiceCompletionRequestDTO(request));
    }

    
    @PostMapping("/{id}/deny")
    public ResponseEntity<?> deny(@PathVariable("id") long id, @RequestBody(required = false) ReviewRequest body, @AuthenticationPrincipal SecurityUser caller){

        ServiceCompletionRequest request = completionRequestRepository.findById(id).orElse(null);

        if (request == null)
            return ResponseEntity.status(400).body("no such request");

        if (request.getStatus() != CompletionStatus.UNDER_ANALYSIS)
            return ResponseEntity.status(400).body("already reviewed");

        String note = noteOf(body);

        if (note != null && note.length() > NOTE_MAX)
            return ResponseEntity.status(400).body("note longer than " + NOTE_MAX + " characters");

        review(request, CompletionStatus.DENIED, note, caller);

        return ResponseEntity.ok(new ServiceCompletionRequestDTO(request));
    }

    private static final int NOTE_MAX = 255;

    private static String noteOf(@Nullable ReviewRequest body){
        return body == null || body.note() == null || body.note().isBlank() ? null : body.note().trim();
    }

    private void review(ServiceCompletionRequest request, CompletionStatus status, @Nullable String note, SecurityUser caller){

        request.setStatus(status);
        request.setReviewedBy(storedUserRepository.getReferenceById(caller.getId()));
        request.setReviewedAt(Instant.now());
        request.setReviewNote(note);

        completionRequestRepository.save(request);
    }


    public record ReviewRequest(@Nullable String note) { }
}
