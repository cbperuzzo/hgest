package com.lumem.hgest.repository.spec;

import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.shift.ShiftFilter;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;

public final class ShiftSpecifications {

    private ShiftSpecifications() { }

    public static Specification<Shift> matching(ShiftFilter filter) {
        return Specification.allOf(
                user(filter.userId()),
                userName(filter.userName()),
                service(filter.serviceId()),
                closed(filter.closed()),
                from(filter.start()),
                to(filter.end())
        );
    }

    public static Specification<Shift> lastMonthByDefault(ShiftFilter filter) {
        return (root, query, cb) -> {
            if (Boolean.TRUE.equals(filter.all()))
                return null;

            DateRange range = DateRange.lastMonthByDefault(filter.start(), filter.end());
            return cb.between(root.get("openDate"), range.start(), range.end());
        };
    }

    public static Specification<Shift> ownedBy(long userId) {
        return user(userId);
    }

    private static Specification<Shift> user(Long userId) {
        return (root, query, cb) -> userId == null ? null : cb.equal(root.get("storedUser").get("id"), userId);
    }

    private static Specification<Shift> userName(String name) {
        return (root, query, cb) -> name == null || name.isBlank()
                ? null
                : cb.like(cb.lower(root.get("storedUser").get("userName")), LikePattern.contains(name.trim()), LikePattern.ESCAPE);
    }

    private static Specification<Shift> service(Long serviceId) {
        return (root, query, cb) -> serviceId == null ? null : cb.equal(root.get("service").get("id"), serviceId);
    }

    private static Specification<Shift> closed(Boolean closed) {
        return (root, query, cb) -> closed == null ? null : cb.equal(root.get("closed"), closed);
    }

    private static Specification<Shift> from(LocalDate date) {
        return (root, query, cb) -> date == null ? null : cb.greaterThanOrEqualTo(root.get("openDate"), date);
    }

    private static Specification<Shift> to(LocalDate date) {
        return (root, query, cb) -> date == null ? null : cb.lessThanOrEqualTo(root.get("openDate"), date);
    }
}
