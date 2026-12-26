package com.lumem.hgest.model.shift;

import java.time.LocalDate;

public record ShiftFilter(
        Long userId,
        Long serviceId,
        Boolean closed,
        LocalDate start,
        LocalDate end,
        Boolean all
) { }
