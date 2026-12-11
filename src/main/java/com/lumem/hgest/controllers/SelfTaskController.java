package com.lumem.hgest.controllers;

import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.model.task.TaskDTO;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.ShiftRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.repository.TaskRepository;
import com.lumem.hgest.security.SecurityUser;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("api/task/self")
@Transactional
public class SelfTaskController {

    private final TaskRepository taskRepository;
    private final ServiceRepository serviceRepository;
    private final ShiftRepository shiftRepository;
    private final StoredUserRepository storedUserRepository;

    public SelfTaskController(TaskRepository taskRepository, ServiceRepository serviceRepository, ShiftRepository shiftRepository, StoredUserRepository storedUserRepository) {
        this.taskRepository = taskRepository;
        this.serviceRepository = serviceRepository;
        this.shiftRepository = shiftRepository;
        this.storedUserRepository = storedUserRepository;
    }

    @GetMapping("/service/{serviceId}")
    public List<TaskDTO> getByService(
            @PathVariable("serviceId") long serviceId,
            @RequestParam(required = false) Boolean done,
            @AuthenticationPrincipal SecurityUser caller
    ){

        if (!storedUserRepository.existsByIdAndAssignedServicesId(caller.getId(), serviceId))
            throw new ApiException(ErrorCode.NOT_ASSIGNED);

        if (!serviceRepository.existsById(serviceId))
            throw new ApiException(ErrorCode.SERVICE_NOT_FOUND);

        List<Task> tasks = done == null
                ? taskRepository.findByServiceId(serviceId)
                : taskRepository.findByServiceIdAndDone(serviceId, done);

        return tasks.stream().map(TaskDTO::new).toList();
    }

    @PostMapping("/{taskId}/done")
    public ResponseEntity<?> markTaskDone(@PathVariable("taskId") long taskId, @AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();

        Task task = taskRepository.findById(taskId)
                .orElseThrow(() -> new ApiException(ErrorCode.TASK_NOT_FOUND));

        if (!storedUserRepository.existsByIdAndAssignedServicesId(userId, task.getService().getId()))
            throw new ApiException(ErrorCode.NOT_ASSIGNED);

        Shift shift = shiftRepository.findFirstByStoredUserIdAndClosedFalseOrderByIdDesc(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NO_OPEN_SHIFT));

        if (shift.getService().getId() != task.getService().getId())
            throw new ApiException(ErrorCode.OPEN_SHIFT_ON_OTHER_SERVICE);

        task.setDone(true);
        task.setCompletionShift(shift);

        taskRepository.save(task);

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

        for (Task task : found){
            task.setDone(true);
            task.setCompletionShift(shift);
        }

        taskRepository.saveAll(found);

        return ResponseEntity.ok().build();
    }

    @PostMapping("/{taskId}/undone")
    public ResponseEntity<?> markTaskUndone(@PathVariable("taskId") long taskId, @AuthenticationPrincipal SecurityUser caller){

        Task task = taskRepository.findById(taskId)
                .orElseThrow(() -> new ApiException(ErrorCode.TASK_NOT_FOUND));

        if (!storedUserRepository.existsByIdAndAssignedServicesId(caller.getId(), task.getService().getId()))
            throw new ApiException(ErrorCode.NOT_ASSIGNED);

        task.setDone(false);
        task.setCompletionShift(null);

        taskRepository.save(task);

        return ResponseEntity.ok().build();
    }

    public record MarkTasksDoneRequest(@NotNull List<Long> taskIds) { }
}
