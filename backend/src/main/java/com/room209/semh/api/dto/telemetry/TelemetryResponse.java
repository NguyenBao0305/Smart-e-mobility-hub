package com.room209.semh.api.dto.telemetry;

import com.room209.semh.common.enums.*;
import java.time.OffsetDateTime;

public record TelemetryResponse(
    String eventId,
    TelemetryProcessingStatus processingStatus,
    String source,
    Object detail,
    String originalStatus,
    String deviceCode,
    TelemetryDeviceType deviceType,
    String status,
    int delaySeconds,
    String detailMessage,
    Long resourceVersion,
    OffsetDateTime processedAt) {
  public TelemetryResponse(
      String id, String processing, String source, Object detail, String original) {
    this(
        id,
        parse(processing),
        source,
        detail,
        original,
        null,
        null,
        processing,
        0,
        null,
        null,
        null);
  }

  public TelemetryResponse(
      String id,
      String processing,
      String source,
      Object detail,
      String original,
      String code,
      TelemetryDeviceType type,
      String status,
      int delay,
      String message,
      Long version,
      OffsetDateTime at) {
    this(
        id,
        parse(processing),
        source,
        detail,
        original,
        code,
        type,
        status,
        delay,
        message,
        version,
        at);
  }

  public TelemetryResponse(
      String id,
      String code,
      TelemetryDeviceType type,
      TelemetryProcessingStatus processing,
      String status,
      int delay,
      String message,
      Long version,
      OffsetDateTime at) {
    this(id, processing, null, null, null, code, type, status, delay, message, version, at);
  }

  private static TelemetryProcessingStatus parse(String value) {
    if (value == null) return null;
    try {
      return TelemetryProcessingStatus.valueOf(value);
    } catch (IllegalArgumentException e) {
      return null;
    }
  }
}
