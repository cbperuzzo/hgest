package com.lumem.hgest.repository.spec;

import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.shift.ShiftFilter;
import jakarta.persistence.criteria.JoinType;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.time.LocalTime;

public final class ShiftSpecifications {

    private ShiftSpecifications() { }

    public static Specification<Shift> matching(ShiftFilter filter) {
        return Specification.allOf(
                user(filter.userId()),
                userName(filter.userName()),
                service(filter.serviceId()),
                os(filter.os()),
                clientName(filter.clientName()),
                closed(filter.closed()),
                from(filter.start(), filter.startTime()),
                to(filter.end(), filter.endTime())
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

    private static Specification<Shift> os(Long os) {
        return (root, query, cb) -> os == null ? null : cb.equal(root.get("service").get("os"), os);
    }

    private static Specification<Shift> clientName(String name) {
        return (root, query, cb) -> name == null || name.isBlank()
                ? null
                : cb.like(cb.lower(ServiceSpecifications.clientName(root.join("service", JoinType.LEFT), cb)),
                        LikePattern.contains(name.trim()), LikePattern.ESCAPE);
    }

    private static Specification<Shift> closed(Boolean closed) {
        return (root, query, cb) -> closed == null ? null : cb.equal(root.get("closed"), closed);
    }

    private static Specification<Shift> from(LocalDate date, LocalTime time) {
        return (root, query, cb) -> {
            if (date == null)
                return null;

            return time == null
                    ? cb.greaterThanOrEqualTo(root.get("openDate"), date)
                    : cb.or(cb.greaterThan(root.get("openDate"), date),
                            cb.and(cb.equal(root.get("openDate"), date), cb.greaterThanOrEqualTo(root.get("openTime"), time)));
        };
    }

    private static Specification<Shift> to(LocalDate date, LocalTime time) {
        return (root, query, cb) -> {
            if (date == null)
                return null;

            return time == null
                    ? cb.lessThanOrEqualTo(root.get("openDate"), date)
                    : cb.or(cb.lessThan(root.get("openDate"), date),
                            cb.and(cb.equal(root.get("openDate"), date), cb.lessThanOrEqualTo(root.get("openTime"), time)));
        };
    }
}
