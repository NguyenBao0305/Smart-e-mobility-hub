package com.room209.semh.api.dto.telemetry;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

public record DemoEventRequest(
    @NotBlank @Size(max = 80) String eventId,
    @NotBlank
        @Pattern(regexp = "VEHICLE_BREAKDOWN|CHARGING_POINT_FAULT|SURGE_ARRIVAL|BATTERY_CRITICAL")
        String eventType,
    @NotBlank @Size(max = 40) String targetCode,
    Map<String, Object> payload,
    @Min(0) @Max(3600) int delaySeconds) {
  public DemoEventRequest {
    eventType = normalize(eventType);
    payload = payload == null ? Map.of() : Map.copyOf(payload);
  }

  public DemoEventRequest(
      String eventId,
      String scenario,
      String hubCode,
      String deviceCode,
      int delay,
      Integer battery,
      BigDecimal power,
      Integer count,
      String error,
      String description) {
    this(
        eventId,
        normalize(scenario),
        "SURGE_ARRIVAL".equals(scenario) ? hubCode : deviceCode,
        legacyPayload(hubCode, battery, power, count, error, description),
        delay);
  }

  @JsonCreator
  public static DemoEventRequest fromJson(
      @JsonProperty("eventId") String id,
      @JsonProperty("eventType") String type,
      @JsonProperty("targetCode") String target,
      @JsonProperty("payload") Map<String, Object> payload,
      @JsonProperty("delaySeconds") int delay,
      @JsonProperty("scenarioType") String scenario,
      @JsonProperty("targetHubCode") String hub,
      @JsonProperty("targetDeviceCode") String device,
      @JsonProperty("simulatedBatteryLevel") Integer battery,
      @JsonProperty("simulatedPowerLimitKw") BigDecimal power,
      @JsonProperty("surgeRequestCount") Integer count,
      @JsonProperty("errorCode") String error,
      @JsonProperty("description") String description) {
    if (type != null && scenario != null && !normalize(type).equals(normalize(scenario)))
      throw new IllegalArgumentException("Conflicting demo event types");
    String event = normalize(type == null ? scenario : type);
    String code = target != null ? target : "SURGE_ARRIVAL".equals(event) ? hub : device;
    var values = new LinkedHashMap<>(legacyPayload(hub, battery, power, count, error, description));
    if (payload != null) values.putAll(payload);
    return new DemoEventRequest(id, event, code, values, delay);
  }

  private static String normalize(String value) {
    if (value == null) return null;
    return switch (value) {
      case "VEHICLE_FAULT" -> "VEHICLE_BREAKDOWN";
      case "BATTERY_DROP_CRITICAL" -> "BATTERY_CRITICAL";
      default -> value;
    };
  }

  private static Map<String, Object> legacyPayload(
      String hub,
      Integer battery,
      BigDecimal power,
      Integer count,
      String error,
      String description) {
    var values = new LinkedHashMap<String, Object>();
    if (hub != null) values.put("hubCode", hub);
    if (battery != null) values.put("batteryLevel", battery);
    if (power != null) values.put("maxPowerLimitKw", power);
    if (count != null) values.put("count", count);
    if (error != null) values.put("faultCode", error);
    if (description != null) values.put("faultDescription", description);
    return values;
  }
}
