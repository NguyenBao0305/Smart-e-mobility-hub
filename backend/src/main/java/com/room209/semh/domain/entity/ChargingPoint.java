package com.room209.semh.domain.entity;

import com.room209.semh.common.enums.ChargingPointStatus;
import com.room209.semh.common.enums.ConnectorType;
import com.room209.semh.common.enums.ResourceReadiness;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

@Entity
@Table(name = "charging_points")
public class ChargingPoint {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "hub_id", nullable = false)
    private Hub hub;

    @Enumerated(EnumType.STRING)
    @Column(name = "connector_type", nullable = false, length = 30)
    private ConnectorType connectorType = ConnectorType.STANDARD;

    @Column(name = "max_power_kw", nullable = false, precision = 6, scale = 2)
    private BigDecimal maxPowerKw = new BigDecimal("11.00");

    @Column(name = "current_power_kw", nullable = false, precision = 6, scale = 2)
    private BigDecimal currentPowerKw = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 25)
    private ChargingPointStatus status = ChargingPointStatus.OutOfService;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 25)
    private ResourceReadiness readiness = ResourceReadiness.NOT_VERIFIED;

    @Column(name = "status_reason", length = 100)
    private String statusReason = "NOT_VERIFIED";

    @Column(name = "cable_connected", nullable = false)
    private boolean cableConnected = false;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "connected_vehicle_id", unique = true)
    private Vehicle connectedVehicle;

    @Column(name = "held_session_id")
    private Long heldSessionId;

    @Column(name = "port_ready_at")
    private OffsetDateTime portReadyAt;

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
    public Hub getHub() { return hub; }
    public void setHub(Hub hub) { this.hub = hub; }
    public ConnectorType getConnectorType() { return connectorType; }
    public void setConnectorType(ConnectorType connectorType) { this.connectorType = connectorType; }
    public BigDecimal getMaxPowerKw() { return maxPowerKw; }
    public void setMaxPowerKw(BigDecimal maxPowerKw) { this.maxPowerKw = maxPowerKw; }
    public BigDecimal getCurrentPowerKw() { return currentPowerKw; }
    public void setCurrentPowerKw(BigDecimal currentPowerKw) { this.currentPowerKw = currentPowerKw; }
    public ChargingPointStatus getStatus() { return status; }
    public void setStatus(ChargingPointStatus status) { this.status = status; }
    public ResourceReadiness getReadiness() { return readiness; }
    public void setReadiness(ResourceReadiness readiness) { this.readiness = readiness; }
    public String getStatusReason() { return statusReason; }
    public void setStatusReason(String statusReason) { this.statusReason = statusReason; }
    public boolean isCableConnected() { return cableConnected; }
    public void setCableConnected(boolean cableConnected) { this.cableConnected = cableConnected; }
    public Vehicle getConnectedVehicle() { return connectedVehicle; }
    public void setConnectedVehicle(Vehicle connectedVehicle) { this.connectedVehicle = connectedVehicle; }
    public Long getHeldSessionId() { return heldSessionId; }
    public void setHeldSessionId(Long heldSessionId) { this.heldSessionId = heldSessionId; }
    public OffsetDateTime getPortReadyAt() { return portReadyAt; }
    public void setPortReadyAt(OffsetDateTime portReadyAt) { this.portReadyAt = portReadyAt; }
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