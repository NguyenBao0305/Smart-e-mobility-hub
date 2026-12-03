package com.room209.semh.domain.entity;

import com.room209.semh.common.enums.TripStatus;
import jakarta.persistence.*;
import java.time.OffsetDateTime;

@Entity
@Table(name = "trips")
public class Trip {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vehicle_id", nullable = false)
    private Vehicle vehicle;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reservation_id", nullable = false, unique = true)
    private Reservation reservation;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "start_hub_id", nullable = false)
    private Hub startHub;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "start_parking_space_id")
    private ParkingSpace startParkingSpace;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "end_hub_id")
    private Hub endHub;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "end_parking_space_id")
    private ParkingSpace endParkingSpace;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TripStatus status = TripStatus.Active;

    @Column(name = "start_battery_level", nullable = false)
    private Integer startBatteryLevel;

    @Column(name = "end_battery_level")
    private Integer endBatteryLevel;

    @Column(name = "started_at", nullable = false)
    private OffsetDateTime startedAt = OffsetDateTime.now();

    @Column(name = "ended_at")
    private OffsetDateTime endedAt;

    @Column(name = "duration_minutes")
    private Integer durationMinutes;

    @Column(name = "auto_charging_triggered", nullable = false)
    private boolean autoChargingTriggered = false;

    @Column(name = "auto_charging_error", columnDefinition = "TEXT")
    private String autoChargingError;

    @Version
    @Column(nullable = false)
    private Long version = 0L;

    // Getters & Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }
    public Vehicle getVehicle() { return vehicle; }
    public void setVehicle(Vehicle vehicle) { this.vehicle = vehicle; }
    public Reservation getReservation() { return reservation; }
    public void setReservation(Reservation reservation) { this.reservation = reservation; }
    public Hub getStartHub() { return startHub; }
    public void setStartHub(Hub startHub) { this.startHub = startHub; }
    public ParkingSpace getStartParkingSpace() { return startParkingSpace; }
    public void setStartParkingSpace(ParkingSpace startParkingSpace) { this.startParkingSpace = startParkingSpace; }
    public Hub getEndHub() { return endHub; }
    public void setEndHub(Hub endHub) { this.endHub = endHub; }
    public ParkingSpace getEndParkingSpace() { return endParkingSpace; }
    public void setEndParkingSpace(ParkingSpace endParkingSpace) { this.endParkingSpace = endParkingSpace; }
    public TripStatus getStatus() { return status; }
    public void setStatus(TripStatus status) { this.status = status; }
    public Integer getStartBatteryLevel() { return startBatteryLevel; }
    public void setStartBatteryLevel(Integer startBatteryLevel) { this.startBatteryLevel = startBatteryLevel; }
    public Integer getEndBatteryLevel() { return endBatteryLevel; }
    public void setEndBatteryLevel(Integer endBatteryLevel) { this.endBatteryLevel = endBatteryLevel; }
    public OffsetDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(OffsetDateTime startedAt) { this.startedAt = startedAt; }
    public OffsetDateTime getEndedAt() { return endedAt; }
    public void setEndedAt(OffsetDateTime endedAt) { this.endedAt = endedAt; }
    public Integer getDurationMinutes() { return durationMinutes; }
    public void setDurationMinutes(Integer durationMinutes) { this.durationMinutes = durationMinutes; }
    public boolean isAutoChargingTriggered() { return autoChargingTriggered; }
    public void setAutoChargingTriggered(boolean autoChargingTriggered) { this.autoChargingTriggered = autoChargingTriggered; }
    public String getAutoChargingError() { return autoChargingError; }
    public void setAutoChargingError(String autoChargingError) { this.autoChargingError = autoChargingError; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}