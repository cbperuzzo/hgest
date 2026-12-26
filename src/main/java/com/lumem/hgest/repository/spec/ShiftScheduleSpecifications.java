package com.lumem.hgest.repository.spec;

import com.lumem.hgest.model.schedule.ShiftSchedule;
import com.lumem.hgest.model.schedule.ShiftScheduleFilter;
import com.lumem.hgest.model.service.Service;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDateTime;

public final class ShiftScheduleSpecifications {

    private ShiftScheduleSpecifications() { }

    public static Specification<ShiftSchedule> matching(ShiftScheduleFilter filter) {
        return Specification.allOf(
                user(filter.userId()),
                service(filter.serviceId()),
                endingAfter(filter.start() == null ? null : filter.start().atStartOfDay()),
                startingBefore(filter.end() == null ? null : filter.end().plusDays(1).atStartOfDay())
        );
    }

    public static Specification<ShiftSchedule> ownedBy(long userId) {
        return user(userId);
    }

    public static Specification<ShiftSchedule> overlapping(LocalDateTime start, LocalDateTime end) {
        return startingBefore(end).and(endingAfter(start));
    }

    public static Specification<ShiftSchedule> otherThan(long id) {
        return (root, query, cb) -> cb.notEqual(root.get("id"), id);
    }

    public static Specification<ShiftSchedule> endedNoEarlierThan(LocalDateTime moment) {
        return (root, query, cb) -> cb.greaterThanOrEqualTo(root.get("endAt"), moment);
    }

    public static Specification<ShiftSchedule> onOpenAssignedService() {
        return (root, query, cb) -> {
            var assigned = query.subquery(Long.class);
            var service = assigned.from(Service.class);
            assigned.select(service.get("id")).where(
                    cb.equal(service.get("id"), root.get("service").get("id")),
                    cb.isFalse(service.get("closed")),
                    cb.equal(service.join("assignees").get("id"), root.get("user").get("id"))
            );
            return cb.exists(assigned);
        };
    }

    private static Specification<ShiftSchedule> user(Long userId) {
        return (root, query, cb) -> userId == null ? null : cb.equal(root.get("user").get("id"), userId);
    }

    private static Specification<ShiftSchedule> service(Long serviceId) {
        return (root, query, cb) -> serviceId == null ? null : cb.equal(root.get("service").get("id"), serviceId);
    }

    private static Specification<ShiftSchedule> startingBefore(LocalDateTime moment) {
        return (root, query, cb) -> moment == null ? null : cb.lessThan(root.get("startAt"), moment);
    }

    private static Specification<ShiftSchedule> endingAfter(LocalDateTime moment) {
        return (root, query, cb) -> moment == null ? null : cb.greaterThan(root.get("endAt"), moment);
    }
}
