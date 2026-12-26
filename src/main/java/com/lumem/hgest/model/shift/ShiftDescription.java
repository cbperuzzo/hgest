package com.lumem.hgest.model.shift;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

public record ShiftDescription(
        @JsonUnwrapped ShiftDTO shift,
        long serviceOs,
        String serviceClientName,
        String userName
) {
    public ShiftDescription(Shift shift){
        this(
                new ShiftDTO(shift),
                shift.getService().getOs(),
                shift.getService().getClientName(),
                shift.getStoredUser().getUserName()
        );
    }
}
