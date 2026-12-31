package com.lumem.hgest.repository.spec;

import com.lumem.hgest.model.bundle.ServiceBundle;
import com.lumem.hgest.model.bundle.ServiceBundleFilter;
import org.springframework.data.jpa.domain.Specification;

public final class ServiceBundleSpecifications {

    private ServiceBundleSpecifications() { }

    public static Specification<ServiceBundle> matching(ServiceBundleFilter filter) {
        return Specification.allOf(text(filter.q()), serialNumber(filter.serialNumber()), closed(filter.closed()));
    }

    private static Specification<ServiceBundle> text(String q) {
        return (root, query, cb) -> {
            if (q == null || q.isBlank())
                return null;

            String text = q.trim();
            var byClient = cb.like(cb.lower(root.get("client").get("name")), LikePattern.contains(text), LikePattern.ESCAPE);

            return text.matches("\\d{1,5}")
                    ? cb.or(byClient, cb.equal(root.get("serialNumber"), Integer.parseInt(text)))
                    : byClient;
        };
    }

    private static Specification<ServiceBundle> serialNumber(Integer serialNumber) {
        return (root, query, cb) -> serialNumber == null ? null : cb.equal(root.get("serialNumber"), serialNumber);
    }

    private static Specification<ServiceBundle> closed(Boolean closed) {
        return (root, query, cb) -> closed == null ? null : cb.equal(root.get("closed"), closed);
    }
}
