package com.lumem.hgest.controllers;

import com.lumem.hgest.model.schedule.ShiftScheduleDTO;
import com.lumem.hgest.repository.ShiftScheduleRepository;
import com.lumem.hgest.repository.spec.ShiftScheduleSpecifications;
import com.lumem.hgest.security.SecurityUser;
import com.lumem.hgest.web.LocalClock;
import jakarta.transaction.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("api/schedule/self")
@Transactional
public class SelfShiftScheduleController {

    private static final int HOURS_KEPT_AFTER_END = 24;

    private final ShiftScheduleRepository scheduleRepository;
    private final LocalClock clock;

    public SelfShiftScheduleController(ShiftScheduleRepository scheduleRepository, LocalClock clock) {
        this.scheduleRepository = scheduleRepository;
        this.clock = clock;
    }

    @GetMapping("")
    public Page<ShiftScheduleDTO> list(
            @PageableDefault(size = 20, sort = {"startAt", "id"}) Pageable pageable,
            @AuthenticationPrincipal SecurityUser caller
    ) {

        return scheduleRepository
                .findAll(ShiftScheduleSpecifications.ownedBy(caller.getId())
                        .and(ShiftScheduleSpecifications.onOpenAssignedService())
                        .and(ShiftScheduleSpecifications.endedNoEarlierThan(clock.now().minusHours(HOURS_KEPT_AFTER_END))), pageable)
                .map(ShiftScheduleDTO::new);
    }
}
