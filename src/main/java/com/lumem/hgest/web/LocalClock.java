package com.lumem.hgest.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;

@Component
public class LocalClock {

    private final ZoneId zone;

    public LocalClock(@Value("${hgest.timezone:America/Sao_Paulo}") String zone) {
        this.zone = ZoneId.of(zone);
    }

    public LocalDateTime now() {
        return LocalDateTime.now(zone);
    }
}
