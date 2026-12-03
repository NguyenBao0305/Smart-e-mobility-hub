package com.room209.semh.domain.entity;

import com.room209.semh.common.enums.ChargingRequestSource;
import com.room209.semh.common.enums.ChargingSessionStatus;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

@Entity
@Table(name = "charging_sessions")
public class ChargingSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vehicle_id", nullable = false)
    private Vehicle vehicle;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "hub_id", nullable = false)
    private Hub hub;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "charging_point_id")
    private ChargingPoint chargingPoint;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "allocation_id", unique = true)
    private ResourceAllocation allocation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "recovery_of_session_id")
    private ChargingSession recoveryOfSession;

    @Enumerated(EnumType.STRING)
    @Column(name = "request_source", nullable = false, length = 25)
    private ChargingRequestSource requestSource;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 25)
    private ChargingSessionStatus status = ChargingSessionStatus.Queued;

    @Column(name = "termination_reason", length = 60)
    private String terminationReason;

    @Column(name = "battery_at_request")
    private Integer batteryAtRequest;

    @Column(name = "urgency_factor", nullable = false, precision = 5, scale = 2)
    private BigDecimal urgencyFactor = BigDecimal.ZERO;

    @Column(name = "priority_score", nullable = false, precision = 8, scale = 4)
    private BigDecimal priorityScore = BigDecimal.ZERO;

    @Column(name = "is_emergency_override", nullable = false)
    private boolean emergencyOverride = false;

    @Column(name = "manual_override_rank")
    private Integer manualOverrideRank;

    @Column(name = "override_reason", columnDefinition = "TEXT")
    private String overrideReason;

    @Column(name = "scheduled_start_time")
    private OffsetDateTime scheduledStartTime;

    @Column(name = "scheduled_end_time")
    private OffsetDateTime scheduledEndTime;

    @Column(name = "actual_started_at")
    private OffsetDateTime actualStartedAt;

    @Column(name = "paused_at")
    private OffsetDateTime pausedAt;

    @Column(name = "ended_at")
    private OffsetDateTime endedAt;

    @Column(name = "queued_at", nullable = false, updatable = false)
    private OffsetDateTime queuedAt = OffsetDateTime.now();

    @Version
    @Column(nullable = false)
    private Long version = 0L;

    // Getters & Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public Vehicle getVehicle() { return vehicle; }
    public void setVehicle(Vehicle vehicle) { this.vehicle = vehicle; }
    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }
    public Hub getHub() { return hub; }
    public void setHub(Hub hub) { this.hub = hub; }
    public ChargingPoint getChargingPoint() { return chargingPoint; }
    public void setChargingPoint(ChargingPoint chargingPoint) { this.chargingPoint = chargingPoint; }
    public ResourceAllocation getAllocation() { return allocation; }
    public void setAllocation(ResourceAllocation allocation) { this.allocation = allocation; }
    public ChargingSession getRecoveryOfSession() { return recoveryOfSession; }
    public void setRecoveryOfSession(ChargingSession recoveryOfSession) { this.recoveryOfSession = recoveryOfSession; }
    public ChargingRequestSource getRequestSource() { return requestSource; }
    public void setRequestSource(ChargingRequestSource requestSource) { this.requestSource = requestSource; }
    public ChargingSessionStatus getStatus() { return status; }
    public void setStatus(ChargingSessionStatus status) { this.status = status; }
    public String getTerminationReason() { return terminationReason; }
    public void setTerminationReason(String terminationReason) { this.terminationReason = terminationReason; }
    public Integer getBatteryAtRequest() { return batteryAtRequest; }
    public void setBatteryAtRequest(Integer batteryAtRequest) { this.batteryAtRequest = batteryAtRequest; }
    public BigDecimal getUrgencyFactor() { return urgencyFactor; }
    public void setUrgencyFactor(BigDecimal urgencyFactor) { this.urgencyFactor = urgencyFactor; }
    public BigDecimal getPriorityScore() { return priorityScore; }
    public void setPriorityScore(BigDecimal priorityScore) { this.priorityScore = priorityScore; }
    public boolean isEmergencyOverride() { return emergencyOverride; }
    public void setEmergencyOverride(boolean emergencyOverride) { this.emergencyOverride = emergencyOverride; }
    public Integer getManualOverrideRank() { return manualOverrideRank; }
    public void setManualOverrideRank(Integer manualOverrideRank) { this.manualOverrideRank = manualOverrideRank; }
    public String getOverrideReason() { return overrideReason; }
    public void setOverrideReason(String overrideReason) { this.overrideReason = overrideReason; }
    public OffsetDateTime getScheduledStartTime() { return scheduledStartTime; }
    public void setScheduledStartTime(OffsetDateTime scheduledStartTime) { this.scheduledStartTime = scheduledStartTime; }
    public OffsetDateTime getScheduledEndTime() { return scheduledEndTime; }
    public void setScheduledEndTime(OffsetDateTime scheduledEndTime) { this.scheduledEndTime = scheduledEndTime; }
    public OffsetDateTime getActualStartedAt() { return actualStartedAt; }
    public void setActualStartedAt(OffsetDateTime actualStartedAt) { this.actualStartedAt = actualStartedAt; }
    public OffsetDateTime getPausedAt() { return pausedAt; }
    public void setPausedAt(OffsetDateTime pausedAt) { this.pausedAt = pausedAt; }
    public OffsetDateTime getEndedAt() { return endedAt; }
    public void setEndedAt(OffsetDateTime endedAt) { this.endedAt = endedAt; }
    public OffsetDateTime getQueuedAt() { return queuedAt; }
    public void setQueuedAt(OffsetDateTime queuedAt) { this.queuedAt = queuedAt; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}