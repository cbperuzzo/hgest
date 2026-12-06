package com.lumem.hgest.controllers;

import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.model.task.TaskDTO;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.ShiftRepository;
import com.lumem.hgest.repository.StoredUserRepository;
import com.lumem.hgest.repository.TaskRepository;
import com.lumem.hgest.security.SecurityUser;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

// task operations for the calling user, limited to the services they are assigned to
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
    public ResponseEntity<?> getByService(
            @PathVariable("serviceId") long serviceId,
            @RequestParam(required = false) Boolean done,
            @AuthenticationPrincipal SecurityUser caller
    ){

        // checked before the existence check, so an unknown id is a 403 too and the
        // caller can't probe which service ids exist
        if (!storedUserRepository.existsByIdAndAssignedServicesId(caller.getId(), serviceId))
            return ResponseEntity.status(403).body("this user is not assigned to this service");

        if (!serviceRepository.existsById(serviceId))
            return ResponseEntity.status(400).body("no such service");

        List<Task> tasks = done == null
                ? taskRepository.findByServiceId(serviceId)
                : taskRepository.findByServiceIdAndDone(serviceId, done);

        return ResponseEntity.ok(tasks.stream().map(TaskDTO::new).toList());
    }

    @PostMapping("/{taskId}/done")
    public ResponseEntity<?> markTaskDone(@PathVariable("taskId") long taskId, @AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();

        if (!taskRepository.existsById(taskId))
            return ResponseEntity.status(400).body("no such task");

        Task task = taskRepository.getReferenceById(taskId);

        if (!storedUserRepository.existsByIdAndAssignedServicesId(userId, task.getService().getId()))
            return ResponseEntity.status(403).body("this user is not assigned to the service of this task");

        if (task.getService().isClosed())
            return ResponseEntity.status(400).body("already closed");

        Optional<Shift> openShift = shiftRepository.findFirstByStoredUserIdAndClosedFalseOrderByIdDesc(userId);

        if (openShift.isEmpty())
            return ResponseEntity.status(400).body("no open shift");


        if (openShift.get().getService().getId() != task.getService().getId())
            return ResponseEntity.status(400).body("the open shift of this user is not on the service of this task");

        task.setDone(true);
        task.setCompletionShift(openShift.get());

        taskRepository.save(task);

        return ResponseEntity.ok().build();
    }


    @PostMapping("/done")
    public ResponseEntity<?> markTasksDone(@Valid @RequestBody MarkTasksDoneRequest request, @AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();

        if (request.taskIds() == null || request.taskIds().isEmpty())
            return ResponseEntity.status(400).body("no tasks provided");

        // findAllById rejects a null element outright, so catch it here as a 400
        if (request.taskIds().contains(null))
            return ResponseEntity.status(400).body("task ids cannot be null");

        Optional<Shift> openShift = shiftRepository.findFirstByStoredUserIdAndClosedFalseOrderByIdDesc(userId);

        if (openShift.isEmpty())
            return ResponseEntity.status(400).body("no open shift");

        Shift shift = openShift.get();
        long serviceId = shift.getService().getId();

        if (!storedUserRepository.existsByIdAndAssignedServicesId(userId, serviceId))
            return ResponseEntity.status(403).body("this user is not assigned to the service of this task");

        if (shift.getService().isClosed())
            return ResponseEntity.status(400).body("already closed");

        List<Long> wanted = request.taskIds().stream().distinct().toList();
        List<Task> found = taskRepository.findAllById(wanted);

        if (found.size() != wanted.size()){
            List<Long> foundIds = found.stream().map(Task::getId).toList();

            return ResponseEntity.status(400).body("no such task: " + wanted.stream()
                    .filter(id -> !foundIds.contains(id))
                    .map(String::valueOf)
                    .collect(Collectors.joining(", ")));
        }

        String otherService = found.stream()
                .filter(task -> task.getService().getId() != serviceId)
                .map(task -> String.valueOf(task.getId()))
                .collect(Collectors.joining(", "));

        if (!otherService.isEmpty())
            return ResponseEntity.status(400).body("the open shift of this user is not on the service of these tasks: " + otherService);

        for (Task task : found){
            task.setDone(true);
            task.setCompletionShift(shift);
        }

        taskRepository.saveAll(found);

        return ResponseEntity.ok().build();
    }


    @PostMapping("/{taskId}/undone")
    public ResponseEntity<?> markTaskUndone(@PathVariable("taskId") long taskId, @AuthenticationPrincipal SecurityUser caller){

        long userId = caller.getId();

        if (!taskRepository.existsById(taskId))
            return ResponseEntity.status(400).body("no such task");

        Task task = taskRepository.getReferenceById(taskId);

        if (!storedUserRepository.existsByIdAndAssignedServicesId(userId, task.getService().getId()))
            return ResponseEntity.status(403).body("this user is not assigned to the service of this task");

        if (task.getService().isClosed())
            return ResponseEntity.status(400).body("already closed");

        task.setDone(false);
        task.setCompletionShift(null);

        taskRepository.save(task);

        return ResponseEntity.ok().build();
    }


    public record MarkTasksDoneRequest(@NotNull List<Long> taskIds) { }
}
