package com.Toine.animeCountdownBackend.models.postgreEntities;

import jakarta.persistence.*;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.Instant;

/** A push reminder for one show on a device without an account. */
@Entity
@Table(name = "guest_reminder",
       uniqueConstraints = @UniqueConstraint(name = "uk_guest_reminder_device_media", columnNames = {"device_id", "media_id"}),
       indexes = @Index(name = "idx_guest_reminder_media", columnList = "media_id"))
public class GuestReminderEntity {
    /** Most reminders one device may hold, the same cap as guest follows. */
    public static final int MAX_PER_DEVICE = 200;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "device_id", nullable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private GuestDeviceEntity device;

    @Column(name = "media_id", nullable = false)
    private Long mediaId;

    @Column(name = "lead_minutes", nullable = false)
    private int leadMinutes;

    @Column(name = "release_type", nullable = false, length = 8)
    @ColumnDefault("'JAPAN'")
    private String releaseType = ReminderEntity.TYPE_JAPAN;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }
    public GuestDeviceEntity getDevice() { return device; }
    public void setDevice(GuestDeviceEntity device) { this.device = device; }
    public Long getMediaId() { return mediaId; }
    public void setMediaId(Long mediaId) { this.mediaId = mediaId; }
    public int getLeadMinutes() { return leadMinutes; }
    public void setLeadMinutes(int leadMinutes) { this.leadMinutes = leadMinutes; }
    public String getReleaseType() { return releaseType; }
    public void setReleaseType(String releaseType) { this.releaseType = releaseType; }
    public Instant getCreatedAt() { return createdAt; }
}
