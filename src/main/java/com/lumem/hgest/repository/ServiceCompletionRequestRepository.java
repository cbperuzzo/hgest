package com.lumem.hgest.repository;

import com.lumem.hgest.model.completion.ServiceCompletionRequest;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ServiceCompletionRequestRepository extends JpaRepository<ServiceCompletionRequest, Long> {
}
