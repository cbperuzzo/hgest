package com.lumem.hgest.controllers;

import com.lumem.hgest.model.completion.CompletionStatus;
import com.lumem.hgest.model.completion.ServiceCompletionRequest;
import com.lumem.hgest.model.completion.ServiceCompletionRequestDTO;
import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.repository.ServiceCompletionRequestRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.security.SecurityUser;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import jakarta.annotation.Nullable;
import jakarta.transaction.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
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
    public ServiceCompletionRequestDTO getById(@PathVariable("id") long id){

        return completionRequestRepository.findById(id)
                .map(ServiceCompletionRequestDTO::new)
                .orElseThrow(() -> new ApiException(ErrorCode.REQUEST_NOT_FOUND));
    }

    @PostMapping("/{id}/accept")
    public ServiceCompletionRequestDTO accept(@PathVariable("id") long id, @RequestBody(required = false) ReviewRequest body, @AuthenticationPrincipal SecurityUser caller){

        ServiceCompletionRequest request = pending(id);
        String note = noteOf(body);

        Service service = request.getShift().getService();

        if (!service.isClosed()){
            service.setClosed(true);
            service.setCloseDate(LocalDate.now());
            service.setCloseTime(LocalTime.now());
        }

        review(request, CompletionStatus.ACCEPTED, note, caller);

        return new ServiceCompletionRequestDTO(request);
    }

    @PostMapping("/{id}/deny")
    public ServiceCompletionRequestDTO deny(@PathVariable("id") long id, @RequestBody(required = false) ReviewRequest body, @AuthenticationPrincipal SecurityUser caller){

        ServiceCompletionRequest request = pending(id);
        String note = noteOf(body);

        review(request, CompletionStatus.DENIED, note, caller);

        return new ServiceCompletionRequestDTO(request);
    }

    private static final int NOTE_MAX = 255;

    private ServiceCompletionRequest pending(long id){
        ServiceCompletionRequest request = completionRequestRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.REQUEST_NOT_FOUND));

        if (request.getStatus() != CompletionStatus.UNDER_ANALYSIS)
            throw new ApiException(ErrorCode.ALREADY_REVIEWED);

        return request;
    }

    private static String noteOf(@Nullable ReviewRequest body){
        String note = body == null || body.note() == null || body.note().isBlank() ? null : body.note().trim();

        if (note != null && note.length() > NOTE_MAX)
            throw new ApiException(ErrorCode.NOTE_TOO_LONG);

        return note;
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
