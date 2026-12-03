package com.room209.semh.domain.entity;

import com.room209.semh.common.enums.IncidentDeviceType;
import com.room209.semh.common.enums.IncidentSeverity;
import com.room209.semh.common.enums.IncidentStatus;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.OffsetDateTime;

@Entity
@Table(name = "incidents")
public class Incident {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "hub_id", nullable = false)
    private Hub hub;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vehicle_id")
    private Vehicle vehicle;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "charging_point_id")
    private ChargingPoint chargingPoint;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "handled_by_operator_id")
    private User handledByOperator;

    @Enumerated(EnumType.STRING)
    @Column(name = "device_type", nullable = false, length = 25)
    private IncidentDeviceType deviceType;

    @Column(name = "error_code", nullable = false, length = 50)
    private String errorCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private IncidentSeverity severity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private IncidentStatus status = IncidentStatus.OPEN;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String description;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "diagnostic_payload", columnDefinition = "jsonb")
    private String diagnosticPayload;

    @Column(name = "resolution_note", columnDefinition = "TEXT")
    private String resolutionNote;

    @Column(name = "occurred_at", nullable = false)
    private OffsetDateTime occurredAt = OffsetDateTime.now();

    @Column(name = "resolved_at")
    private OffsetDateTime resolvedAt;

    @Version
    @Column(nullable = false)
    private Long version = 0L;

    // Getters & Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public Hub getHub() { return hub; }
    public void setHub(Hub hub) { this.hub = hub; }
    public Vehicle getVehicle() { return vehicle; }
    public void setVehicle(Vehicle vehicle) { this.vehicle = vehicle; }
    public ChargingPoint getChargingPoint() { return chargingPoint; }
    public void setChargingPoint(ChargingPoint chargingPoint) { this.chargingPoint = chargingPoint; }
    public User getHandledByOperator() { return handledByOperator; }
    public void setHandledByOperator(User handledByOperator) { this.handledByOperator = handledByOperator; }
    public IncidentDeviceType getDeviceType() { return deviceType; }
    public void setDeviceType(IncidentDeviceType deviceType) { this.deviceType = deviceType; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public IncidentSeverity getSeverity() { return severity; }
    public void setSeverity(IncidentSeverity severity) { this.severity = severity; }
    public IncidentStatus getStatus() { return status; }
    public void setStatus(IncidentStatus status) { this.status = status; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getDiagnosticPayload() { return diagnosticPayload; }
    public void setDiagnosticPayload(String diagnosticPayload) { this.diagnosticPayload = diagnosticPayload; }
    public String getResolutionNote() { return resolutionNote; }
    public void setResolutionNote(String resolutionNote) { this.resolutionNote = resolutionNote; }
    public OffsetDateTime getOccurredAt() { return occurredAt; }
    public void setOccurredAt(OffsetDateTime occurredAt) { this.occurredAt = occurredAt; }
    public OffsetDateTime getResolvedAt() { return resolvedAt; }
    public void setResolvedAt(OffsetDateTime resolvedAt) { this.resolvedAt = resolvedAt; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}