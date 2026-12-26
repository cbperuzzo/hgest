package com.lumem.hgest.repository;

import com.lumem.hgest.model.task.Task;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;

public interface TaskRepository extends JpaRepository<Task, Long>, JpaSpecificationExecutor<Task> {

    List<Task> findByCompletionShiftId(long shiftId);

    long countByServiceIdAndDone(long serviceId, boolean done);
}
