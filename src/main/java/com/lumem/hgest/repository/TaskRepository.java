package com.lumem.hgest.repository;

import com.lumem.hgest.model.task.Task;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;

public interface TaskRepository extends JpaRepository<Task, Long>, JpaSpecificationExecutor<Task> {

    @Override
    @EntityGraph(attributePaths = {"assignees", "service", "service.bundle", "service.bundle.client", "service.bundle.clientAddress"})
    List<Task> findAll(Specification<Task> spec, Sort sort);

    List<Task> findByCompletionShiftId(long shiftId);

    List<Task> findByServiceIdAndDoneFalse(long serviceId);

    long countByServiceIdAndDone(long serviceId, boolean done);
}
