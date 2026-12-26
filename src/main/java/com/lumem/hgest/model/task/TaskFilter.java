package com.lumem.hgest.model.task;

import jakarta.validation.constraints.NotNull;

public record TaskFilter(@NotNull Long serviceId, Boolean done) { }
