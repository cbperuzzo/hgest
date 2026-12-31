package com.lumem.hgest.model.shift;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

public record ShiftDescription(
        @JsonUnwrapped ShiftDTO shift,
        int bundleSerial,
        int serviceSerial,
        String serviceDescription,
        String serviceClientName,
        String userName
) {
    public ShiftDescription(Shift shift){
        this(
                new ShiftDTO(shift),
                shift.getService().getBundle().getSerialNumber(),
                shift.getService().getSerialNumber(),
                shift.getService().getDescription(),
                shift.getService().getBundle().getClient().getName(),
                shift.getStoredUser().getUserName()
        );
    }
}
