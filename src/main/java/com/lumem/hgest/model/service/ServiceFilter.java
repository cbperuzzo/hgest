package com.lumem.hgest.model.service;

import java.time.LocalDate;

public record ServiceFilter(
        String q,
        Long bundleId,
        Integer bundleSerial,
        Boolean closed,
        LocalDate startDate,
        LocalDate endDate,
        Boolean all
) { }
