package com.room209.semh.domain.entity;

import com.room209.semh.common.enums.HubOperationalStatus;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

@Entity
@Table(name = "hubs")
public class Hub {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, length = 255)
    private String location;

    @Column(name = "latitude")
    private Double latitude;

    @Column(name = "longitude")
    private Double longitude;

    @Column(name = "parking_capacity", nullable = false)
    private Integer parkingCapacity;

    @Column(name = "max_power_limit_kw", nullable = false, precision = 8, scale = 2)
    private BigDecimal maxPowerLimitKw = new BigDecimal("60.00");

    @Enumerated(EnumType.STRING)
    @Column(name = "operational_status", nullable = false, length = 25)
    private HubOperationalStatus operationalStatus = HubOperationalStatus.ACTIVE;

    @Column(name = "last_telemetry_at")
    private OffsetDateTime lastTelemetryAt;

    @Version
    @Column(nullable = false)
    private Long version = 0L;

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
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }
    public Double getLatitude() { return latitude; }
    public void setLatitude(Double latitude) { this.latitude = latitude; }
    public Double getLongitude() { return longitude; }
    public void setLongitude(Double longitude) { this.longitude = longitude; }
    public Integer getParkingCapacity() { return parkingCapacity; }
    public void setParkingCapacity(Integer parkingCapacity) { this.parkingCapacity = parkingCapacity; }
    public BigDecimal getMaxPowerLimitKw() { return maxPowerLimitKw; }
    public void setMaxPowerLimitKw(BigDecimal maxPowerLimitKw) { this.maxPowerLimitKw = maxPowerLimitKw; }
    public HubOperationalStatus getOperationalStatus() { return operationalStatus; }
    public void setOperationalStatus(HubOperationalStatus operationalStatus) { this.operationalStatus = operationalStatus; }
    public OffsetDateTime getLastTelemetryAt() { return lastTelemetryAt; }
    public void setLastTelemetryAt(OffsetDateTime lastTelemetryAt) { this.lastTelemetryAt = lastTelemetryAt; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
}