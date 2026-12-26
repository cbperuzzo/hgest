package com.lumem.hgest.repository.spec;

import java.time.LocalDate;

public record DateRange(LocalDate start, LocalDate end) {

    public static DateRange lastMonthByDefault(LocalDate start, LocalDate end) {
        LocalDate resolvedEnd = end == null ? LocalDate.now() : end;
        LocalDate resolvedStart = start == null ? resolvedEnd.minusMonths(1) : start;

        return new DateRange(resolvedStart, resolvedEnd);
    }
}
