package com.room209.semh.api.dto.incident;

import java.time.OffsetDateTime;
import java.util.Map;

public record IncidentResponse(
    long id,
    String code,
    long hubId,
    String hubCode,
    String hubName,
    String deviceType,
    Long vehicleId,
    String vehicleCode,
    String vehicleModel,
    Long chargingPointId,
    String chargingPointCode,
    String errorCode,
    String severity,
    String status,
    String description,
    Long handledByOperatorId,
    OffsetDateTime acknowledgedAt,
    OffsetDateTime occurredAt,
    OffsetDateTime resolvedAt,
    String resolutionNote,
    OffsetDateTime slaAlertedAt,
    long version,
    Map<String, Object> diagnostic,
    Map<String, Object> maintenance) {}
