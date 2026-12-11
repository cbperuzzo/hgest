package com.lumem.hgest.repository;

import com.lumem.hgest.model.completion.CompletionStatus;
import com.lumem.hgest.model.completion.ServiceCompletionRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;

public interface ServiceCompletionRequestRepository extends JpaRepository<ServiceCompletionRequest, Long> {

    boolean existsByShiftServiceIdAndStatusIn(long serviceId, Collection<CompletionStatus> statuses);

    Page<ServiceCompletionRequest> findByStatus(CompletionStatus status, Pageable pageable);

    Page<ServiceCompletionRequest> findByShiftServiceId(long serviceId, Pageable pageable);

    Page<ServiceCompletionRequest> findByShiftServiceIdAndStatus(long serviceId, CompletionStatus status, Pageable pageable);
}
