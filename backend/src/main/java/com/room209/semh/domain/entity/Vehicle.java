package com.room209.semh.domain.entity;

import com.room209.semh.common.enums.OwnershipType;
import com.room209.semh.common.enums.ResourceReadiness;
import com.room209.semh.common.enums.VehicleStatus;
import jakarta.persistence.*;
import java.time.OffsetDateTime;

@Entity
@Table(name = "vehicles")
public class Vehicle {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Column(name = "license_plate", length = 30)
    private String licensePlate;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vehicle_type_id", nullable = false)
    private VehicleType vehicleType;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "current_hub_id")
    private Hub currentHub;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "current_parking_space_id", unique = true)
    private ParkingSpace currentParkingSpace;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "owner_user_id")
    private User ownerUser;

    @Enumerated(EnumType.STRING)
    @Column(name = "ownership_type", nullable = false, length = 20)
    private OwnershipType ownershipType = OwnershipType.SHARED;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 25)
    private VehicleStatus status = VehicleStatus.OutOfService;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 25)
    private ResourceReadiness readiness = ResourceReadiness.NOT_VERIFIED;

    @Column(name = "status_reason", length = 100)
    private String statusReason = "NOT_VERIFIED";

    @Column(name = "battery_level")
    private Integer batteryLevel;

    @Column(name = "needs_charging", nullable = false)
    private boolean needsCharging = false;

    @Column(name = "cable_connected", nullable = false)
    private boolean cableConnected = false;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "held_by_user_id")
    private User heldByUser;

    @Column(name = "active_hold_id", length = 60)
    private String activeHoldId;

    @Column(name = "last_telemetry_at")
    private OffsetDateTime lastTelemetryAt;

    @Version
    @Column(name = "resource_version", nullable = false)
    private Long resourceVersion = 0L;

    @Column(name = "allocation_version", nullable = false)
    private Long allocationVersion = 0L;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt = OffsetDateTime.now();

    @PreUpdate
    public void onPreUpdate() {
        this.updatedAt = OffsetDateTime.now();
    }

    // Getters & Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getLicensePlate() { return licensePlate; }
    public void setLicensePlate(String licensePlate) { this.licensePlate = licensePlate; }
    public VehicleType getVehicleType() { return vehicleType; }
    public void setVehicleType(VehicleType vehicleType) { this.vehicleType = vehicleType; }
    public Hub getCurrentHub() { return currentHub; }
    public void setCurrentHub(Hub currentHub) { this.currentHub = currentHub; }
    public ParkingSpace getCurrentParkingSpace() { return currentParkingSpace; }
    public void setCurrentParkingSpace(ParkingSpace currentParkingSpace) { this.currentParkingSpace = currentParkingSpace; }
    public User getOwnerUser() { return ownerUser; }
    public void setOwnerUser(User ownerUser) { this.ownerUser = ownerUser; }
    public OwnershipType getOwnershipType() { return ownershipType; }
    public void setOwnershipType(OwnershipType ownershipType) { this.ownershipType = ownershipType; }
    public VehicleStatus getStatus() { return status; }
    public void setStatus(VehicleStatus status) { this.status = status; }
    public ResourceReadiness getReadiness() { return readiness; }
    public void setReadiness(ResourceReadiness readiness) { this.readiness = readiness; }
    public String getStatusReason() { return statusReason; }
    public void setStatusReason(String statusReason) { this.statusReason = statusReason; }
    public Integer getBatteryLevel() { return batteryLevel; }
    public void setBatteryLevel(Integer batteryLevel) { this.batteryLevel = batteryLevel; }
    public boolean isNeedsCharging() { return needsCharging; }
    public void setNeedsCharging(boolean needsCharging) { this.needsCharging = needsCharging; }
    public boolean isCableConnected() { return cableConnected; }
    public void setCableConnected(boolean cableConnected) { this.cableConnected = cableConnected; }
    public User getHeldByUser() { return heldByUser; }
    public void setHeldByUser(User heldByUser) { this.heldByUser = heldByUser; }
    public String getActiveHoldId() { return activeHoldId; }
    public void setActiveHoldId(String activeHoldId) { this.activeHoldId = activeHoldId; }
    public OffsetDateTime getLastTelemetryAt() { return lastTelemetryAt; }
    public void setLastTelemetryAt(OffsetDateTime lastTelemetryAt) { this.lastTelemetryAt = lastTelemetryAt; }
    public Long getResourceVersion() { return resourceVersion; }
    public void setResourceVersion(Long resourceVersion) { this.resourceVersion = resourceVersion; }
    public Long getAllocationVersion() { return allocationVersion; }
    public void setAllocationVersion(Long allocationVersion) { this.allocationVersion = allocationVersion; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
}