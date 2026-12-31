package com.lumem.hgest.model.service;

import java.time.LocalDate;

public record ServiceFilter(
        String q,
        Long bundleId,
        Integer bundleSerial,
        Integer serialNumber,
        Boolean closed,
        LocalDate startDate,
        LocalDate endDate,
        Boolean all
) { }
