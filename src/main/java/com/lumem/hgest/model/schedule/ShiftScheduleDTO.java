package com.lumem.hgest.model.schedule;

import com.lumem.hgest.model.service.AddressDTO;

import java.time.LocalDate;
import java.time.LocalTime;

public record ShiftScheduleDTO(
        long id,
        long serviceId,
        long serviceOs,
        String serviceClientName,
        AddressDTO serviceAddress,
        long userId,
        String userName,
        LocalDate startDate,
        LocalTime startTime,
        LocalDate endDate,
        LocalTime endTime
) {

    public ShiftScheduleDTO(ShiftSchedule schedule) {
        this(
                schedule.getId(),
                schedule.getService().getId(),
                schedule.getService().getOs(),
                schedule.getService().getClientName(),
                AddressDTO.of(schedule.getService().getAddress()),
                schedule.getUser().getId(),
                schedule.getUser().getUserName(),
                schedule.getStartAt().toLocalDate(),
                schedule.getStartAt().toLocalTime(),
                schedule.getEndAt().toLocalDate(),
                schedule.getEndAt().toLocalTime()
        );
    }
}
