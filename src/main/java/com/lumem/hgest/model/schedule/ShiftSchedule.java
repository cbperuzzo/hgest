package com.lumem.hgest.model.schedule;

import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.user.StoredUser;
import jakarta.persistence.*;

import java.time.LocalDateTime;

@Entity
public class ShiftSchedule {

    @Id
    @GeneratedValue
    private long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "service_id", nullable = false)
    private Service service;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private StoredUser user;

    @Column(nullable = false)
    private LocalDateTime startAt;

    @Column(nullable = false)
    private LocalDateTime endAt;

    public ShiftSchedule() {
    }

    public ShiftSchedule(Service service, StoredUser user) {
        this.service = service;
        this.user = user;
    }

    public void setPeriod(LocalDateTime startAt, LocalDateTime endAt) {
        this.startAt = startAt;
        this.endAt = endAt;
    }

    public long getId() {
        return id;
    }

    public Service getService() {
        return service;
    }

    public StoredUser getUser() {
        return user;
    }

    public LocalDateTime getStartAt() {
        return startAt;
    }

    public LocalDateTime getEndAt() {
        return endAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ShiftSchedule other)) return false;
        return getId() != 0 && getId() == other.getId();
    }

    @Override
    public int hashCode() {
        return ShiftSchedule.class.hashCode();
    }
}
