package com.lumem.hgest.model.shift;

import jakarta.persistence.*;

@Entity
public class ShiftPhoto {

    @Id
    @GeneratedValue
    private long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shift_id", nullable = false)
    private Shift shift;

    @Column(nullable = false)
    private String storageKey;

    public ShiftPhoto() {
    }

    public ShiftPhoto(Shift shift, String storageKey) {
        this.shift = shift;
        this.storageKey = storageKey;
    }

    public long getId() {
        return id;
    }

    public Shift getShift() {
        return shift;
    }

    public String getStorageKey() {
        return storageKey;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ShiftPhoto other)) return false;
        return getId() != 0 && getId() == other.getId();
    }

    @Override
    public int hashCode() {
        return ShiftPhoto.class.hashCode();
    }
}
