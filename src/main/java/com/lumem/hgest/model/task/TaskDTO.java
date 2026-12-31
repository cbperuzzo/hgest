package com.lumem.hgest.model.task;

import com.lumem.hgest.model.service.AddressDTO;
import com.lumem.hgest.model.user.StoredUser;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

public record TaskDTO(
        long id,
        int serialNumber,
        boolean done,
        String description,
        LocalDateTime expectedStart,
        LocalDateTime expectedEnd,
        List<Assignee> assignees,
        long serviceId,
        int bundleSerial,
        int serviceSerial,
        String serviceDescription,
        String serviceClientName,
        AddressDTO serviceAddress,
        Long completionShiftId
) {

    public record Assignee(long id, String userName) { }

    public TaskDTO(Task task) {
        this(
                task.getId(),
                task.getSerialNumber(),
                task.isDone(),
                task.getDescription(),
                task.getExpectedStart(),
                task.getExpectedEnd(),
                task.getAssignees().stream()
                        .sorted(Comparator.comparing(StoredUser::getUserName))
                        .map(user -> new Assignee(user.getId(), user.getUserName()))
                        .toList(),
                task.getService().getId(),
                task.getService().getBundle().getSerialNumber(),
                task.getService().getSerialNumber(),
                task.getService().getDescription(),
                task.getService().getBundle().getClient().getName(),
                AddressDTO.of(task.getService().getBundle().getAddress()),
                task.getCompletionShift() == null ? null : task.getCompletionShift().getId()
        );
    }
}
