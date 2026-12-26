package com.lumem.hgest.bootstrap;

import com.lumem.hgest.model.shift.Shift;
import com.lumem.hgest.repository.ShiftRepository;
import jakarta.transaction.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class ShiftPhotoMigration implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(ShiftPhotoMigration.class);

    private final ShiftRepository shiftRepository;

    public ShiftPhotoMigration(ShiftRepository shiftRepository) {
        this.shiftRepository = shiftRepository;
    }

    @Override
    @Transactional
    public void run(String... args) {
        List<Shift> shifts = shiftRepository.findByImageSourceIsNotNull();

        if (shifts.isEmpty())
            return;

        shifts.forEach(Shift::moveImageSourceToPhotos);
        shiftRepository.saveAll(shifts);

        log.info("moved the photo of {} shift(s) to shift_photo", shifts.size());
    }
}
