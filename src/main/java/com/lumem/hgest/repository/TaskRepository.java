package com.lumem.hgest.repository;

import com.lumem.hgest.model.task.Task;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TaskRepository extends JpaRepository<Task, Long> {

    List<Task> findByServiceId(long serviceId);

    List<Task> findByServiceIdAndDone(long serviceId, boolean done);

    List<Task> findByCompletionShiftId(long shiftId);

    long countByServiceIdAndDone(long serviceId, boolean done);
}
