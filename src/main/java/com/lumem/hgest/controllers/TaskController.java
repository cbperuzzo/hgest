package com.lumem.hgest.controllers;

import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.model.task.TaskDTO;
import com.lumem.hgest.model.task.TaskFilter;
import com.lumem.hgest.model.user.StoredUser;
import com.lumem.hgest.repository.ServiceRepository;
import com.lumem.hgest.repository.StoredUserRepository;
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
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("api/task")
@Transactional
@PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN','DEV')")
public class TaskController {

    private final TaskRepository taskRepository;
    private final ServiceRepository serviceRepository;
    private final StoredUserRepository storedUserRepository;

    public TaskController(TaskRepository taskRepository, ServiceRepository serviceRepository, StoredUserRepository storedUserRepository) {
        this.taskRepository = taskRepository;
        this.serviceRepository = serviceRepository;
        this.storedUserRepository = storedUserRepository;
    }

    @PostMapping("/create")
    public TaskDTO create(@Valid @RequestBody CreateTaskRequest request){

        Service service = serviceRepository.findForUpdate(request.serviceId())
                .orElseThrow(() -> new ApiException(ErrorCode.SERVICE_NOT_FOUND));

        if (service.isClosed())
            throw new ApiException(ErrorCode.SERVICE_CLOSED);

        if (request.description() == null || request.description().isBlank())
            throw new ApiException(ErrorCode.TASK_DESCRIPTION_EMPTY);

        if (request.userIds() == null || request.userIds().isEmpty())
            throw new ApiException(ErrorCode.NO_USERS);

        if (service.getNextTaskSerial() == null)
            throw new ApiException(ErrorCode.SERIAL_LIMIT_REACHED);

        Task task = new Task();
        task.placeIn(service);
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

    private void applyAssignees(Task task, @Nullable List<Long> userIds){

        if (userIds == null)
            return;

        if (userIds.contains(null))
            throw new ApiException(ErrorCode.INVALID_ID, "user ids cannot be null");

        List<Long> added = userIds.stream().distinct().filter(id -> !task.isAssignedTo(id)).toList();
        List<StoredUser> found = storedUserRepository.findAllById(added);

        if (found.size() != added.size()) {
            Set<Long> foundIds = found.stream().map(StoredUser::getId).collect(Collectors.toSet());

            throw new ApiException(ErrorCode.USER_NOT_FOUND, "no such user: " + added.stream()
                    .filter(id -> !foundIds.contains(id))
                    .map(String::valueOf)
                    .collect(Collectors.joining(", ")));
        }

        String inactive = found.stream()
                .filter(user -> !user.isActive())
                .map(StoredUser::getUserName)
                .collect(Collectors.joining(", "));

        if (!inactive.isEmpty())
            throw new ApiException(ErrorCode.USER_INACTIVE, "inactive user: " + inactive);

        task.getAssignees().removeIf(user -> !userIds.contains(user.getId()));
        task.getAssignees().addAll(found);
        task.getService().getAssignees().addAll(found);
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
