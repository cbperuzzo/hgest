package com.lumem.hgest.repository;

import com.lumem.hgest.model.completion.CompletionStatus;
import com.lumem.hgest.model.completion.ServiceCompletionRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;

public interface ServiceCompletionRequestRepository extends JpaRepository<ServiceCompletionRequest, Long> {

    // the service is reached through the request's shift (shift.service.id)
    boolean existsByShiftServiceIdAndStatusIn(long serviceId, Collection<CompletionStatus> statuses);
}
