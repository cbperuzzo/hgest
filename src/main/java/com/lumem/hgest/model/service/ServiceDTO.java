package com.lumem.hgest.model.service;

import java.time.LocalDate;
import java.time.LocalTime;

public record ServiceDTO(
        long id,
        long os,
        LocalDate openDate,
        LocalTime openTime,
        LocalDate closeDate,
        LocalTime closeTime,
        boolean closed,
        LocalDate expectedStartDate,
        LocalTime expectedStartTime,
        LocalDate expectedEndDate,
        LocalTime expectedEndTime,
        AddressDTO address,
        String clientName,
        Long clientId,
        Long addressId
) {

    public ServiceDTO(Service service) {
        this(
                service.getId(),
                service.getOs(),
                service.getOpenDate(),
                service.getOpenTime(),
                service.getCloseDate(),
                service.getCloseTime(),
                service.isClosed(),
                service.getExpectedStartDate(),
                service.getExpectedStartTime(),
                service.getExpectedEndDate(),
                service.getExpectedEndTime(),
                AddressDTO.of(service.getAddress()),
                service.getClientName(),
                service.getClient() == null ? null : service.getClient().getId(),
                service.getClientAddress() == null ? null : service.getClientAddress().getId()
        );
    }
}
