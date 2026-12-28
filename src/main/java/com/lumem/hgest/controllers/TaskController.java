package com.lumem.hgest.controllers;

import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.model.task.TaskDTO;
import com.lumem.hgest.model.task.TaskFilter;
import com.lumem.hgest.model.user.StoredUser;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.TaskRepository;
import com.lumem.hgest.repository.spec.TaskSpecifications;
import com.lumem.hgest.web.error.ApiException;
import com.lumem.hgest.web.error.ErrorCode;
import jakarta.annotation.Nullable;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
    public TaskDTO create(@Valid @RequestBody CreateTaskRequest request){

        Service service = serviceRepository.findById(request.serviceId())
                .orElseThrow(() -> new ApiException(ErrorCode.SERVICE_NOT_FOUND));

        if (service.isClosed())
            throw new ApiException(ErrorCode.SERVICE_CLOSED);

        if (request.description() == null || request.description().isBlank())
            throw new ApiException(ErrorCode.TASK_DESCRIPTION_EMPTY);

        Task task = new Task();
        task.setService(service);
        task.setDescription(request.description().trim());
        applyPeriod(task, request.expectedStart(), request.expectedEnd());
        applyAssignees(task, request.userIds());

        return new TaskDTO(taskRepository.save(task));
    }

    @GetMapping("")
    public List<TaskDTO> list(TaskFilter filter){

        if (filter.serviceId() == null && filter.userId() == null)
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "send serviceId or userId");

        if (filter.serviceId() != null && !serviceRepository.existsById(filter.serviceId()))
            throw new ApiException(ErrorCode.SERVICE_NOT_FOUND);

        return taskRepository.findAll(TaskSpecifications.matching(filter), Sort.by("id"))
                .stream()
                .map(TaskDTO::new)
                .toList();
    }

    @PostMapping("/update/{id}")
    public TaskDTO update(@PathVariable("id") long id, @Valid @RequestBody UpdateTaskRequest request){

        Task task = find(id);

        if (request.description() != null && !request.description().isBlank())
            task.setDescription(request.description().trim());

        if (request.expectedStart() != null || request.expectedEnd() != null)
            applyPeriod(task,
                    request.expectedStart() == null ? task.getExpectedStart() : request.expectedStart(),
                    request.expectedEnd() == null ? task.getExpectedEnd() : request.expectedEnd());

        applyAssignees(task, request.userIds());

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

    private static void applyPeriod(Task task, @Nullable LocalDateTime start, @Nullable LocalDateTime end){

        if (start == null || end == null || !end.isAfter(start))
            throw new ApiException(ErrorCode.INVALID_EXPECTED_PERIOD);

        task.setExpectedStart(start);
        task.setExpectedEnd(end);
    }

    private static void applyAssignees(Task task, @Nullable List<Long> userIds){

        if (userIds == null)
            return;

        if (userIds.contains(null))
            throw new ApiException(ErrorCode.INVALID_ID, "user ids cannot be null");

        Map<Long, StoredUser> team = Stream.concat(task.getService().getAssignees().stream(), task.getAssignees().stream())
                .collect(Collectors.toMap(StoredUser::getId, Function.identity(), (a, b) -> a));

        String outsiders = userIds.stream()
                .filter(id -> !team.containsKey(id))
                .map(String::valueOf)
                .collect(Collectors.joining(", "));

        if (!outsiders.isEmpty())
            throw new ApiException(ErrorCode.USER_NOT_ON_SERVICE, "not assigned to the service: " + outsiders);

        Set<StoredUser> wanted = userIds.stream().map(team::get).collect(Collectors.toCollection(LinkedHashSet::new));

        String inactive = wanted.stream()
                .filter(user -> !user.isActive() && !task.isAssignedTo(user.getId()))
                .map(StoredUser::getUserName)
                .collect(Collectors.joining(", "));

        if (!inactive.isEmpty())
            throw new ApiException(ErrorCode.USER_INACTIVE, "inactive user: " + inactive);

        task.getAssignees().retainAll(wanted);
        task.getAssignees().addAll(wanted);
    }

    public record CreateTaskRequest(
            @NotNull Long serviceId,
            @Size(max = 255) String description,
            @Nullable LocalDateTime expectedStart,
            @Nullable LocalDateTime expectedEnd,
            @Nullable List<Long> userIds
    ) {}

    public record UpdateTaskRequest(
            @Nullable @Size(max = 255) String description,
            @Nullable LocalDateTime expectedStart,
            @Nullable LocalDateTime expectedEnd,
            @Nullable List<Long> userIds
    ) {}

}
