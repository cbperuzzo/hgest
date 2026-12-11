package com.lumem.hgest.controllers;

import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.model.task.TaskDTO;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.TaskRepository;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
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
@PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
public class TaskController {

    private final TaskRepository taskRepository;
    private final ServiceRepository serviceRepository;

    public TaskController(TaskRepository taskRepository, ServiceRepository serviceRepository) {
        this.taskRepository = taskRepository;
        this.serviceRepository = serviceRepository;
    }

    @PostMapping("/create")
    public List<TaskDTO> create(@Valid @RequestBody CreateTasksRequest request){

        Service service = serviceRepository.findById(request.serviceId())
                .orElseThrow(() -> new ApiException(ErrorCode.SERVICE_NOT_FOUND));

        if (service.isClosed())
            throw new ApiException(ErrorCode.SERVICE_CLOSED);

        if (request.tasks() == null || request.tasks().isEmpty())
            throw new ApiException(ErrorCode.NO_TASKS);

        List<Integer> blank = new ArrayList<>();

        for (int i = 0; i < request.tasks().size(); i++){
            NewTask newTask = request.tasks().get(i);

            if (newTask == null || newTask.description() == null || newTask.description().isBlank())
                blank.add(i + 1);
        }

        if (!blank.isEmpty())
            throw new ApiException(ErrorCode.TASK_DESCRIPTION_EMPTY, "task descriptions cannot be empty: " +
                    blank.stream().map(String::valueOf).collect(Collectors.joining(", ")));

        List<Task> toCreate = new ArrayList<>();

        for (NewTask newTask : request.tasks()){
            Task task = new Task();
            task.setDescription(newTask.description().trim());
            task.setDone(false);
            task.setService(service);

            toCreate.add(task);
        }

        return taskRepository.saveAll(toCreate).stream().map(TaskDTO::new).toList();
    }

    @GetMapping("/service/{serviceId}")
    public List<TaskDTO> getByService(
            @PathVariable("serviceId") long serviceId,
            @RequestParam(required = false) Boolean done
    ){

        if (!serviceRepository.existsById(serviceId))
            throw new ApiException(ErrorCode.SERVICE_NOT_FOUND);

        List<Task> tasks = done == null
                ? taskRepository.findByServiceId(serviceId)
                : taskRepository.findByServiceIdAndDone(serviceId, done);

        return tasks.stream().map(TaskDTO::new).toList();
    }

    @PostMapping("/update/{id}")
    public TaskDTO update(@PathVariable("id") long id, @Valid @RequestBody UpdateTaskRequest request){

        Task task = find(id);

        if (request.description() != null && !request.description().isBlank())
            task.setDescription(request.description().trim());

        return new TaskDTO(taskRepository.save(task));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable("id") long id){

        Task task = find(id);

        task.getService().getTasks().remove(task);
        taskRepository.delete(task);

        return ResponseEntity.noContent().build();
    }

    private Task find(long id){
        return taskRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.TASK_NOT_FOUND));
    }

    public record CreateTasksRequest(@NotNull Long serviceId, @NotNull List<NewTask> tasks) {}

    public record NewTask(String description) {}

    public record UpdateTaskRequest(@Nullable String description) {}

}
