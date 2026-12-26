package com.lumem.hgest.repository.spec;

import com.lumem.hgest.model.user.StoredUser;
import com.lumem.hgest.model.user.UserFilter;
import org.springframework.data.jpa.domain.Specification;

public final class UserSpecifications {

    private UserSpecifications() { }

    public static Specification<StoredUser> matching(UserFilter filter) {
        return Specification.allOf(name(filter.name()), assignedToService(filter.serviceId()));
    }

    private static Specification<StoredUser> name(String name) {
        return (root, query, cb) -> name == null || name.isBlank()
                ? null
                : cb.like(cb.lower(root.get("userName")), LikePattern.contains(name), LikePattern.ESCAPE);
    }

    private static Specification<StoredUser> assignedToService(Long serviceId) {
        return (root, query, cb) -> serviceId == null
                ? null
                : cb.equal(root.join("assignedServices").get("id"), serviceId);
    }
}
