package com.lumem.hgest.model.completion;

import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.user.StoredUser;

import java.time.Instant;

public record ServiceCompletionRequestDTO(
        long id,
        CompletionStatus status,
        long shiftId,
        long serviceId,
        int bundleSerial,
        int serviceSerial,
        String serviceDescription,
        String serviceClientName,
        boolean serviceClosed,
        long requestedById,
        String requestedByName,
        Instant requestedAt,
        Long reviewedById,
        String reviewedByName,
        Instant reviewedAt,
        String reviewNote
) {

    public ServiceCompletionRequestDTO(ServiceCompletionRequest request) {
        this(request, request.getShift(), request.getShift().getService(), request.getShift().getStoredUser(), request.getReviewedBy());
    }

    private ServiceCompletionRequestDTO(ServiceCompletionRequest request, Shift shift, Service service, StoredUser requester, StoredUser reviewer) {
        this(
                request.getId(),
                request.getStatus(),
                shift.getId(),
                service.getId(),
                service.getBundle().getSerialNumber(),
                service.getSerialNumber(),
                service.getDescription(),
                service.getBundle().getClient().getName(),
                service.isClosed(),
                requester.getId(),
                requester.getUserName(),
                request.getRequestedAt(),
                reviewer == null ? null : reviewer.getId(),
                reviewer == null ? null : reviewer.getUserName(),
                request.getReviewedAt(),
                request.getReviewNote()
        );
    }
}
