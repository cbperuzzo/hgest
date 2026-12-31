package com.lumem.hgest.model.shift;

import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.time.LocalTime;

public record ShiftFilter(
        Long userId,
        String userName,
        Long serviceId,
        Long bundleId,
        Integer bundleSerial,
        String clientName,
        Boolean closed,
        LocalDate start,
        @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime startTime,
        LocalDate end,
        @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime endTime,
        Boolean all
) { }
