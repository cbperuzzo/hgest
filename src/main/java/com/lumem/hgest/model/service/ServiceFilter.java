package com.lumem.hgest.model.service;

import java.time.LocalDate;

public record ServiceFilter(
        String q,
        Long os,
        Boolean closed,
        LocalDate startDate,
        LocalDate endDate,
        LocalDate expectedStart,
        LocalDate expectedEnd,
        Boolean all
) { }
