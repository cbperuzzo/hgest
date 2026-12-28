package com.lumem.hgest.controllers;

import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.model.task.TaskDTO;
import com.lumem.hgest.model.task.TaskFilter;
import com.lumem.hgest.repository.ShiftRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.repository.TaskRepository;
import com.lumem.hgest.repository.spec.TaskSpecifications;
import com.lumem.hgest.security.SecurityUser;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("api/task/self")
@Transactional
public class SelfTaskController {

    private final TaskRepository taskRepository;
    private final ShiftRepository shiftRepository;
    private final StoredUserRepository storedUserRepository;
    private final ZoneId zone;

    public SelfTaskController(TaskRepository taskRepository, ShiftRepository shiftRepository, StoredUserRepository storedUserRepository, @Value("${hgest.timezone:America/Sao_Paulo}") String timezone) {
        this.taskRepository = taskRepository;
        this.shiftRepository = shiftRepository;
        this.storedUserRepository = storedUserRepository;
        this.zone = ZoneId.of(timezone);
    }

    @GetMapping("")
    public List<TaskDTO> list(TaskFilter filter, @AuthenticationPrincipal SecurityUser caller){

        if (filter.serviceId() != null && !storedUserRepository.existsByIdAndAssignedServicesId(caller.getId(), filter.serviceId()))
            throw new ApiException(ErrorCode.NOT_ASSIGNED);

        Specification<Task> spec = TaskSpecifications.matching(filter);

        if (filter.serviceId() == null)
            spec = spec.and(TaskSpecifications.assignedTo(caller.getId()));

        return taskRepository.findAll(spec.and(TaskSpecifications.orderedByNearestStart(LocalDateTime.now(zone).minusDays(1))), Sort.unsorted())
                .stream()
                .map(TaskDTO::new)
                .toList();
    }

    @PostMapping("/{taskId}/done")
    public ResponseEntity<?> markTaskDone(@PathVariable("taskId") long taskId, @AuthenticationPrincipal SecurityUser caller){

        Task task = findOwn(taskId, caller.getId());

        Shift shift = shiftRepository.findFirstByStoredUserIdAndClosedFalseOrderByIdDesc(caller.getId())
                .orElseThrow(() -> new ApiException(ErrorCode.NO_OPEN_SHIFT));

        if (shift.getService().getId() != task.getService().getId())
            throw new ApiException(ErrorCode.OPEN_SHIFT_ON_OTHER_SERVICE);

        complete(task, shift);

        return ResponseEntity.ok().build();
    }

    @PostMapping("/done")
    public ResponseEntity<?> markTasksDone(@Valid @RequestBody MarkTasksDoneRequest request, @AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();

        if (request.taskIds() == null || request.taskIds().isEmpty())
            throw new ApiException(ErrorCode.NO_TASKS);

        if (request.taskIds().contains(null))
            throw new ApiException(ErrorCode.INVALID_ID, "task ids cannot be null");

        Shift shift = shiftRepository.findFirstByStoredUserIdAndClosedFalseOrderByIdDesc(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NO_OPEN_SHIFT));

        long serviceId = shift.getService().getId();

        if (!storedUserRepository.existsByIdAndAssignedServicesId(userId, serviceId))
            throw new ApiException(ErrorCode.NOT_ASSIGNED);

        List<Long> wanted = request.taskIds().stream().distinct().toList();
        List<Task> found = taskRepository.findAllById(wanted);

        if (found.size() != wanted.size()){
            List<Long> foundIds = found.stream().map(Task::getId).toList();

            throw new ApiException(ErrorCode.TASK_NOT_FOUND, "no such task: " + wanted.stream()
                    .filter(id -> !foundIds.contains(id))
                    .map(String::valueOf)
                    .collect(Collectors.joining(", ")));
        }

        String otherService = found.stream()
                .filter(task -> task.getService().getId() != serviceId)
                .map(task -> String.valueOf(task.getId()))
                .collect(Collectors.joining(", "));

        if (!otherService.isEmpty())
            throw new ApiException(ErrorCode.OPEN_SHIFT_ON_OTHER_SERVICE,
                    "the open shift of this user is not on the service of these tasks: " + otherService);

        String notMine = found.stream()
                .filter(task -> !task.isAssignedTo(userId))
                .map(task -> String.valueOf(task.getId()))
                .collect(Collectors.joining(", "));

        if (!notMine.isEmpty())
            throw new ApiException(ErrorCode.TASK_NOT_ASSIGNED, "this user is not assigned to these tasks: " + notMine);

        if (shift.getService().isClosed())
            throw new ApiException(ErrorCode.SERVICE_CLOSED);

        found.forEach(task -> complete(task, shift));

        return ResponseEntity.ok().build();
    }

    @PostMapping("/{taskId}/undone")
    public ResponseEntity<?> markTaskUndone(@PathVariable("taskId") long taskId, @AuthenticationPrincipal SecurityUser caller){

        Task task = findOwn(taskId, caller.getId());

        task.setDone(false);
        task.setCompletionShift(null);

        taskRepository.save(task);

        return ResponseEntity.ok().build();
    }

    private Task findOwn(long taskId, long userId){

        Task task = taskRepository.findById(taskId)
                .orElseThrow(() -> new ApiException(ErrorCode.TASK_NOT_FOUND));

        if (!storedUserRepository.existsByIdAndAssignedServicesId(userId, task.getService().getId()))
            throw new ApiException(ErrorCode.NOT_ASSIGNED);

        if (!task.isAssignedTo(userId))
            throw new ApiException(ErrorCode.TASK_NOT_ASSIGNED);

        if (task.getService().isClosed())
            throw new ApiException(ErrorCode.SERVICE_CLOSED);

        return task;
    }

    private void complete(Task task, Shift shift){

        if (task.isDone())
            return;

        task.setDone(true);
        task.setCompletionShift(shift);
        taskRepository.save(task);
    }

    public record MarkTasksDoneRequest(@NotNull List<Long> taskIds) { }
}
