package com.room209.semh.domain.entity;

import com.room209.semh.common.enums.TelemetryDeviceType;
import com.room209.semh.common.enums.TelemetryProcessingStatus;
import com.room209.semh.common.enums.TelemetrySource;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.OffsetDateTime;

@Entity
@Table(name = "telemetry_events")
public class TelemetryEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false, unique = true, length = 80)
    private String eventId;

    @Enumerated(EnumType.STRING)
    @Column(name = "device_type", nullable = false, length = 25)
    private TelemetryDeviceType deviceType;

    @Column(name = "device_code", nullable = false, length = 40)
    private String deviceCode;

    @Column(name = "event_type", nullable = false, length = 40)
    private String eventType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 25)
    private TelemetrySource source = TelemetrySource.SIMULATED;

    @Column(name = "occurred_at", nullable = false)
    private OffsetDateTime occurredAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "processing_status", nullable = false, length = 30)
    private TelemetryProcessingStatus processingStatus;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String payload;

    @Column(name = "processed_at", nullable = false)
    private OffsetDateTime processedAt = OffsetDateTime.now();

    // Getters & Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getEventId() { return eventId; }
    public void setEventId(String eventId) { this.eventId = eventId; }
    public TelemetryDeviceType getDeviceType() { return deviceType; }
    public void setDeviceType(TelemetryDeviceType deviceType) { this.deviceType = deviceType; }
    public String getDeviceCode() { return deviceCode; }
    public void setDeviceCode(String deviceCode) { this.deviceCode = deviceCode; }
    public String getEventType() { return eventType; }
    public void setEventType(String eventType) { this.eventType = eventType; }
    public TelemetrySource getSource() { return source; }
    public void setSource(TelemetrySource source) { this.source = source; }
    public OffsetDateTime getOccurredAt() { return occurredAt; }
    public void setOccurredAt(OffsetDateTime occurredAt) { this.occurredAt = occurredAt; }
    public TelemetryProcessingStatus getProcessingStatus() { return processingStatus; }
    public void setProcessingStatus(TelemetryProcessingStatus processingStatus) { this.processingStatus = processingStatus; }
    public String getPayload() { return payload; }
    public void setPayload(String payload) { this.payload = payload; }
    public OffsetDateTime getProcessedAt() { return processedAt; }
    public void setProcessedAt(OffsetDateTime processedAt) { this.processedAt = processedAt; }
}