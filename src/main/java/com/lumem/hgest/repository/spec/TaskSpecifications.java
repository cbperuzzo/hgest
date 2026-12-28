package com.lumem.hgest.repository.spec;

import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.model.task.TaskFilter;
import jakarta.persistence.criteria.Path;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDateTime;

public final class TaskSpecifications {

    private TaskSpecifications() { }

    public static Specification<Task> matching(TaskFilter filter) {
        return Specification.allOf(
                service(filter.serviceId()),
                assignedTo(filter.userId()),
                done(filter.done()),
                serviceClosed(filter.serviceClosed())
        );
    }

    public static Specification<Task> assignedTo(Long userId) {
        return (root, query, cb) -> {
            if (userId == null)
                return null;

            var assigned = query.subquery(Long.class);
            var task = assigned.from(Task.class);
            assigned.select(task.get("id"))
                    .where(cb.equal(task.get("id"), root.get("id")),
                            cb.equal(task.join("assignees").get("id"), userId));
            return cb.exists(assigned);
        };
    }

    public static Specification<Task> orderedByNearestStart(LocalDateTime oldestCurrent) {
        return (root, query, cb) -> {
            Path<LocalDateTime> expected = root.get("expectedStart");
            var current = cb.greaterThanOrEqualTo(expected, oldestCurrent);

            query.orderBy(
                    cb.asc(cb.selectCase().when(cb.isNull(expected), 2).when(current, 0).otherwise(1)),
                    cb.asc(cb.<LocalDateTime>selectCase().when(current, expected).otherwise(cb.nullLiteral(LocalDateTime.class))),
                    cb.desc(expected),
                    cb.asc(root.get("id"))
            );
            return null;
        };
    }

    private static Specification<Task> service(Long serviceId) {
        return (root, query, cb) -> serviceId == null ? null : cb.equal(root.get("service").get("id"), serviceId);
    }

    private static Specification<Task> done(Boolean done) {
        return (root, query, cb) -> done == null ? null : cb.equal(root.get("done"), done);
    }

    private static Specification<Task> serviceClosed(Boolean closed) {
        return (root, query, cb) -> closed == null ? null : cb.equal(root.get("service").get("closed"), closed);
    }
}
