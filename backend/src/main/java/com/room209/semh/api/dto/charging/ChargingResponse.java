package com.room209.semh.api.dto.charging;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record ChargingResponse(
    OffsetDateTime connectionDeadline,
    Long schedulingConfigVersion,
    long sessionId,
    String code,
    long hubId,
    long vehicleId,
    Long chargingPointId,
    String status,
    BigDecimal priorityScore,
    boolean emergencyOverride,
    Integer manualOverrideRank,
    String overrideReason,
    OffsetDateTime overrideExpiresAt,
    OffsetDateTime scheduledStartTime,
    OffsetDateTime scheduledEndTime,
    OffsetDateTime actualStartedAt,
    OffsetDateTime endedAt,
    String terminationReason,
    Long recoveryOfSessionId,
    long version) {}
