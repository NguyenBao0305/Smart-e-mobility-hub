package com.room209.semh.api.dto.telemetry;

import com.room209.semh.common.enums.TelemetryDeviceType;
import com.room209.semh.common.enums.TelemetrySource;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

public record TelemetryRequest(
    String eventId,
    TelemetryDeviceType deviceType,
    String deviceCode,
    String eventType,
    OffsetDateTime occurredAt,
    Map<String, Object> payload,
    TelemetrySource source) {
  public TelemetryRequest {
    payload = payload == null ? Map.of() : Map.copyOf(payload);
    source = source == null ? TelemetrySource.SIMULATED : source;
  }

  public TelemetryRequest(
      String eventId,
      String type,
      String code,
      String event,
      OffsetDateTime at,
      Map<String, Object> payload) {
    this(
        eventId,
        TelemetryDeviceType.valueOf(type),
        code,
        event,
        at,
        payload,
        TelemetrySource.SIMULATED);
  }

  public TelemetryRequest(
      String eventId,
      String type,
      String code,
      String event,
      OffsetDateTime at,
      Map<String, Object> payload,
      TelemetrySource source) {
    this(eventId, TelemetryDeviceType.valueOf(type), code, event, at, payload, source);
  }

  /** DB01's typed measurement contract enters the same UC28 pipeline. */
  public TelemetryRequest(
      String eventId,
      TelemetryDeviceType type,
      String code,
      String event,
      TelemetrySource source,
      OffsetDateTime at,
      Integer battery,
      Boolean cable,
      BigDecimal power,
      BigDecimal maxPower,
      Boolean occupied,
      String fault,
      String description,
      String hub) {
    this(
        eventId,
        type,
        code,
        event,
        at,
        measurements(battery, cable, power, maxPower, occupied, fault, description, hub),
        source);
  }

  public Integer batteryLevel() {
    return payload.get("batteryLevel") instanceof Number n ? n.intValue() : null;
  }

  public Boolean cableConnected() {
    return (Boolean) payload.get("cableConnected");
  }

  public BigDecimal currentPowerKw() {
    return number("currentPowerKw");
  }

  public BigDecimal maxPowerLimitKw() {
    return number("maxPowerLimitKw");
  }

  public Boolean occupied() {
    return (Boolean) payload.get("occupied");
  }

  public String faultCode() {
    return (String) payload.get("faultCode");
  }

  public String faultDescription() {
    return (String) payload.get("faultDescription");
  }

  public String hubCode() {
    return (String) payload.get("hubCode");
  }

  private BigDecimal number(String field) {
    return payload.get(field) == null ? null : new BigDecimal(payload.get(field).toString());
  }

  private static Map<String, Object> measurements(
      Integer battery,
      Boolean cable,
      BigDecimal power,
      BigDecimal maxPower,
      Boolean occupied,
      String fault,
      String description,
      String hub) {
    var values = new LinkedHashMap<String, Object>();
    if (battery != null) values.put("batteryLevel", battery);
    if (cable != null) values.put("cableConnected", cable);
    if (power != null) values.put("currentPowerKw", power);
    if (maxPower != null) values.put("maxPowerLimitKw", maxPower);
    if (occupied != null) values.put("occupied", occupied);
    if (fault != null) values.put("faultCode", fault);
    if (description != null) values.put("faultDescription", description);
    if (hub != null) values.put("hubCode", hub);
    return values;
  }
}
