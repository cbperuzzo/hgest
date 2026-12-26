package com.lumem.hgest.model.schedule;

import java.time.LocalDate;

public record ShiftScheduleFilter(
        Long userId,
        Long serviceId,
        LocalDate start,
        LocalDate end
) { }
