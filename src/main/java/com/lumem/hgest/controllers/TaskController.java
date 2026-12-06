package com.lumem.hgest.controllers;

import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.model.task.TaskDTO;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.TaskRepository;
import jakarta.annotation.Nullable;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("api/task")
@Transactional
public class TaskController {

    private final TaskRepository taskRepository;
    private final ServiceRepository serviceRepository;

    public TaskController(TaskRepository taskRepository, ServiceRepository serviceRepository) {
        this.taskRepository = taskRepository;
        this.serviceRepository = serviceRepository;
    }

    @PostMapping("/create")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public ResponseEntity<?> create(@Valid @RequestBody CreateTasksRequest request){

        if (!serviceRepository.existsById(request.serviceId()))
            return ResponseEntity.status(400).body("no such service");

        Service service = serviceRepository.getReferenceById(request.serviceId());

        if (service.isClosed())
            return ResponseEntity.status(400).body("already closed");

        if (request.tasks() == null || request.tasks().isEmpty())
            return ResponseEntity.status(400).body("no tasks provided");

        List<Integer> blank = new ArrayList<>();

        for (int i = 0; i < request.tasks().size(); i++){
            NewTask newTask = request.tasks().get(i);

            if (newTask == null || newTask.description() == null || newTask.description().isBlank())
                blank.add(i + 1);
        }

        if (!blank.isEmpty())
            return ResponseEntity.status(400).body("task descriptions cannot be empty: " +
                    blank.stream().map(String::valueOf).collect(Collectors.joining(", ")));

        List<Task> toCreate = new ArrayList<>();

        for (NewTask newTask : request.tasks()){
            Task task = new Task();
            task.setDescription(newTask.description().trim());
            task.setDone(false);
            task.setService(service);

            toCreate.add(task);
        }

        return ResponseEntity.ok(
                taskRepository.saveAll(toCreate).stream().map(TaskDTO::new).toList()
        );
    }

    // workers use api/task/self/service/{serviceId}, which is limited to their assigned services
    @GetMapping("/service/{serviceId}")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public ResponseEntity<?> getByService(
            @PathVariable("serviceId") long serviceId,
            @RequestParam(required = false) Boolean done
    ){

        if (!serviceRepository.existsById(serviceId))
            return ResponseEntity.status(400).body("no such service");

        List<Task> tasks = done == null
                ? taskRepository.findByServiceId(serviceId)
                : taskRepository.findByServiceIdAndDone(serviceId, done);

        return ResponseEntity.ok(tasks.stream().map(TaskDTO::new).toList());
    }

    @PostMapping("/update/{id}")
    @PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
    public ResponseEntity<?> update(@PathVariable("id") long id, @Valid @RequestBody UpdateTaskRequest request){

        if (!taskRepository.existsById(id))
            return ResponseEntity.status(400).body("no such task");

        Task task = taskRepository.getReferenceById(id);

        if (task.getService().isClosed())
            return ResponseEntity.status(400).body("already closed");

        if (request.description() != null && !request.description().isBlank())
            task.setDescription(request.description().trim());

        taskRepository.save(task);

        return ResponseEntity.ok().build();
    }


    public record CreateTasksRequest(@NotNull Long serviceId, @NotNull List<NewTask> tasks) {}

    public record NewTask(String description) {}

    public record UpdateTaskRequest(@Nullable String description) {}

}
