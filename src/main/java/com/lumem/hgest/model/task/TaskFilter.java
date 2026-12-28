package com.lumem.hgest.model.task;

public record TaskFilter(Long serviceId, Long userId, Boolean done, Boolean serviceClosed) { }
