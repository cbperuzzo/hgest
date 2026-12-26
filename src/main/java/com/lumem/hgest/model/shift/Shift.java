package com.lumem.hgest.model.shift;

import com.lumem.hgest.model.service.Service;
import com.lumem.hgest.model.task.Task;
import com.lumem.hgest.model.user.StoredUser;
import jakarta.annotation.Nullable;
import jakarta.persistence.*;
import org.hibernate.annotations.Formula;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Entity
public class Shift {

    @Id
    @GeneratedValue
    private long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "UserEmployee_id")
    private StoredUser storedUser;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "service_id")
    private Service service;

    private String segment;
    private LocalTime openTime;
    private LocalDate openDate;

    @Nullable
    private LocalTime closeTime;

    private String description;

    private String imageSource;

    @Nullable
    private LocalDate closeDate;

    private boolean closed;

    private Long totalMinutes;

    private Instant registeredOpening;

    private Instant registeredClosing;

    @OneToMany(mappedBy = "completionShift",fetch = FetchType.LAZY)
    private Set<Task> completedTasks = new LinkedHashSet<>();

    @OneToMany(mappedBy = "shift", fetch = FetchType.LAZY, cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<ShiftPhoto> photos = new ArrayList<>();

    @Formula("(select count(*) from shift_photo p where p.shift_id = id)")
    private int photoCount;

    public Shift(){

    }

    //open
    public Shift(StoredUser storedUser, String segment, LocalTime openTime, LocalDate openDate) {
        this.storedUser = storedUser;
        this.segment = segment;
        this.openTime = openTime;
        this.openDate = openDate;
    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public StoredUser getStoredUser() {
        return storedUser;
    }

    public void setStoredUser(StoredUser storedUser) {
        this.storedUser = storedUser;
    }


    public String getSegment() {
        return segment;
    }

    public void setSegment(String segment) {
        this.segment = segment;
    }

    public LocalTime getOpenTime() {
        return openTime;
    }

    public void setOpenTime(LocalTime openTime) {
        this.openTime = openTime;
    }

    public LocalDate getOpenDate() {
        return openDate;
    }

    public void setOpenDate(LocalDate openDate) {
        this.openDate = openDate;
    }

    @Nullable
    public LocalTime getCloseTime() {
        return closeTime;
    }

    public void setCloseTime(@Nullable LocalTime closeTime) {
        this.closeTime = closeTime;
    }

    @Nullable
    public LocalDate getCloseDate() {
        return closeDate;
    }

    public void setCloseDate(@Nullable LocalDate closeDate) {
        this.closeDate = closeDate;
    }

    public boolean isClosed() {
        return closed;
    }

    public void setClosed(boolean closed) {
        this.closed = closed;
    }

    public Long getTotalMinutes() {
        return totalMinutes;
    }

    public void setTotalMinutes(Long totalMinutes) {
        this.totalMinutes = totalMinutes;
    }

    public Service getService() {
        return service;
    }

    public void setService(Service service) {
        this.service = service;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public void moveImageSourceToPhotos() {
        photos.add(new ShiftPhoto(this, imageSource));
        imageSource = null;
    }

    public List<ShiftPhoto> getPhotos() {
        return photos;
    }

    public int getPhotoCount() {
        return photoCount;
    }

    public Instant getRegisteredOpening() {
        return registeredOpening;
    }

    public void setRegisteredOpening(Instant registeredOpening) {
        this.registeredOpening = registeredOpening;
    }

    public Instant getRegisteredClosing() {
        return registeredClosing;
    }

    public void setRegisteredClosing(Instant registeredClosing) {
        this.registeredClosing = registeredClosing;
    }

    public Set<Task> getCompletedTasks() {
        return completedTasks;
    }

    public void setCompletedTasks(Set<Task> completedTasks) {
        this.completedTasks = completedTasks;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Shift other)) return false;
        return getId() != 0 && getId() == other.getId();
    }

    @Override
    public int hashCode() {
        return Shift.class.hashCode();
    }
}
