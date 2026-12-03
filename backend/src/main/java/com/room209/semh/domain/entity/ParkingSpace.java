package com.room209.semh.domain.entity;

import com.room209.semh.common.enums.ParkingSpaceStatus;
import com.room209.semh.common.enums.ResourceReadiness;
import jakarta.persistence.*;
import java.time.OffsetDateTime;

@Entity
@Table(name = "parking_spaces")
public class ParkingSpace {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(nullable = false, unique = true, length = 30)
  private String code;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "hub_id", nullable = false)
  private Hub hub;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 25)
  private ParkingSpaceStatus status = ParkingSpaceStatus.Available;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 25)
  private ResourceReadiness readiness = ResourceReadiness.VERIFIED;

  @Column(name = "telemetry_source", length = 25)
  private String telemetrySource = "SIMULATED";

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "held_by_user_id")
  private User heldByUser;

  @Column(name = "active_hold_id", length = 60)
  private String activeHoldId;

  @OneToOne(mappedBy = "currentParkingSpace", fetch = FetchType.LAZY)
  private Vehicle occupyingVehicle;

  @Version
  @Column(name = "resource_version", nullable = false)
  private Long resourceVersion = 0L;

  @Column(name = "allocation_version", nullable = false)
  private Long allocationVersion = 0L;

  @Column(name = "last_updated_at")
  private OffsetDateTime lastUpdatedAt = OffsetDateTime.now();

  public Long getId() {
    return id;
  }

  public void setId(Long id) {
    this.id = id;
  }

  public String getCode() {
    return code;
  }

  public void setCode(String code) {
    this.code = code;
  }

  public Hub getHub() {
    return hub;
  }

  public void setHub(Hub hub) {
    this.hub = hub;
  }

  public ParkingSpaceStatus getStatus() {
    return status;
  }

  public void setStatus(ParkingSpaceStatus status) {
    this.status = status;
  }

  public ResourceReadiness getReadiness() {
    return readiness;
  }

  public void setReadiness(ResourceReadiness readiness) {
    this.readiness = readiness;
  }

  public String getTelemetrySource() {
    return telemetrySource;
  }

  public void setTelemetrySource(String source) {
    this.telemetrySource = source;
  }

  public User getHeldByUser() {
    return heldByUser;
  }

  public void setHeldByUser(User heldByUser) {
    this.heldByUser = heldByUser;
  }

  public String getActiveHoldId() {
    return activeHoldId;
  }

  public void setActiveHoldId(String activeHoldId) {
    this.activeHoldId = activeHoldId;
  }

  public Vehicle getOccupyingVehicle() {
    return occupyingVehicle;
  }

  public void setOccupyingVehicle(Vehicle occupyingVehicle) {
    this.occupyingVehicle = occupyingVehicle;
  }

  public Long getResourceVersion() {
    return resourceVersion;
  }

  public void setResourceVersion(Long resourceVersion) {
    this.resourceVersion = resourceVersion;
  }

  public Long getAllocationVersion() {
    return allocationVersion;
  }

  public void setAllocationVersion(Long allocationVersion) {
    this.allocationVersion = allocationVersion;
  }

  public OffsetDateTime getLastUpdatedAt() {
    return lastUpdatedAt;
  }

  public void setLastUpdatedAt(OffsetDateTime lastUpdatedAt) {
    this.lastUpdatedAt = lastUpdatedAt;
  }
}
