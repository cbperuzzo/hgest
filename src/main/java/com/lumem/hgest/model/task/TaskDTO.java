package com.lumem.hgest.model.task;

public record TaskDTO(
        long id,
        boolean done,
        String description,
        long serviceId,
        Long completionShiftId
) {

    public TaskDTO(Task task) {
        this(
                task.getId(),
                task.isDone(),
                task.getDescription(),
                task.getService().getId(),
                task.getCompletionShift() == null ? null : task.getCompletionShift().getId()
        );
    }
}
