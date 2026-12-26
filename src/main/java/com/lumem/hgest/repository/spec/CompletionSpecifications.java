package com.lumem.hgest.repository.spec;

import com.lumem.hgest.model.completion.CompletionFilter;
import com.lumem.hgest.model.completion.CompletionStatus;
import com.lumem.hgest.model.completion.ServiceCompletionRequest;
import org.springframework.data.jpa.domain.Specification;

public final class CompletionSpecifications {

    private CompletionSpecifications() { }

    public static Specification<ServiceCompletionRequest> matching(CompletionFilter filter) {
        return Specification.allOf(status(filter.status()), service(filter.serviceId()));
    }

    private static Specification<ServiceCompletionRequest> status(CompletionStatus status) {
        return (root, query, cb) -> status == null ? null : cb.equal(root.get("status"), status);
    }

    private static Specification<ServiceCompletionRequest> service(Long serviceId) {
        return (root, query, cb) -> serviceId == null
                ? null
                : cb.equal(root.get("shift").get("service").get("id"), serviceId);
    }
}
