package com.room209.semh.api.controller;

import com.room209.semh.common.Db;
import com.room209.semh.common.Json;
import com.room209.semh.scheduler.IoTDeviceSimulatorJob;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Provides read-only IoT telemetry and charging activity for monitoring clients. */
@RestController
@RequestMapping("/api/v1/iot-monitor")
public class IoTMonitorController {

  private final Db db;
  private final Json json;
  private final Clock clock;
  private final Optional<IoTDeviceSimulatorJob> simulator;
  private final String mode;
  private final long hubScanIntervalMs;
  private final long iotSimIntervalMs;

  public IoTMonitorController(
      Db db,
      Json json,
      Clock clock,
      Optional<IoTDeviceSimulatorJob> simulator,
      @Value("${semh.mode:STANDARD}") String mode,
      @Value("${semh.hub-scan-interval:30000}") long hubScanIntervalMs,
      @Value("${semh.iot-sim-interval:1000}") long iotSimIntervalMs) {
    this.db = db;
    this.json = json;
    this.clock = clock;
    this.simulator = simulator;
    this.mode = mode;
    this.hubScanIntervalMs = hubScanIntervalMs;
    this.iotSimIntervalMs = iotSimIntervalMs;
  }

  /**
   * Returns monitor metadata, charging statistics, live sessions, and filtered recent events.
   *
   * @param limit requested event count, clamped to the range 1–200
   * @param deviceType optional exact device type
   * @param eventType optional exact event type
   * @param deviceCode optional case-insensitive device code pattern
   * @return monitoring feed with camelCase response keys
   */
  @GetMapping("/feed")
  @Transactional(readOnly = true)
  public Map<String, Object> feed(
      @RequestParam(defaultValue = "80") int limit,
      @RequestParam(required = false) String deviceType,
      @RequestParam(required = false) String eventType,
      @RequestParam(required = false) String deviceCode) {

    int clampedLimit = Math.clamp(limit, 1, 200);
    deviceType = normalizeFilter(deviceType);
    eventType = normalizeFilter(eventType);
    deviceCode = normalizeFilter(deviceCode);

    Map<String, Object> response = new LinkedHashMap<>();
    response.put("serverTime", OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS));
    response.put("mode", mode);
    response.put("simulatorActive", simulator.map(IoTDeviceSimulatorJob::isActive).orElse(false));
    response.put("hubScanIntervalSec", Math.max(1L, hubScanIntervalMs / 1000L));
    response.put("iotTickIntervalSec", Math.max(1L, iotSimIntervalMs / 1000L));
    response.put("summary", summary());
    response.put("liveCharging", liveCharging());
    response.put("events", events(deviceType, eventType, deviceCode, clampedLimit));
    return response;
  }

  /** Builds aggregate counts and total charging power. */
  private Map<String, Object> summary() {
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("totalEvents", db.count("select count(*) from telemetry_events"));
    result.put(
        "activeCharging",
        db.count("select count(*) from charging_sessions where status='Active'"));
    result.put(
        "scheduledCharging",
        db.count("select count(*) from charging_sessions where status='Scheduled'"));
    result.put(
        "queuedCharging",
        db.count("select count(*) from charging_sessions where status='Queued'"));
    result.put(
        "connectedPorts",
        db.count("select count(*) from charging_points where cable_connected=true"));
    result.put(
        "totalPowerKw",
        db.jdbc.queryForObject(
            "select coalesce(sum(current_power_kw),0) from charging_points", BigDecimal.class));
    return result;
  }

  /** Retrieves ongoing sessions and sessions that ended within the last ten minutes. */
  private List<Map<String, Object>> liveCharging() {
    return db.rows(
            """
            select s.id as session_id, s.code, s.status, s.request_source, s.termination_reason,
                   s.vehicle_id, v.code as vehicle_code, v.status as vehicle_status, v.battery_level,
                   h.code as hub_code, h.name as hub_name, p.code as point_code,
                   coalesce(p.cable_connected, false) as cable_connected,
                   coalesce(p.current_power_kw, 0) as current_power_kw,
                   s.scheduled_start_time, s.scheduled_end_time, s.ended_at
            from charging_sessions s
            join vehicles v on v.id = s.vehicle_id
            join hubs h on h.id = s.hub_id
            left join charging_points p on p.id = s.charging_point_id
            where s.status in ('Queued', 'Scheduled', 'Active', 'Paused')
               or (s.status in ('Completed', 'Expired', 'InterruptedByFault') and s.ended_at >= ?)
            order by case s.status
                       when 'Active' then 1
                       when 'Scheduled' then 2
                       when 'Queued' then 3
                       when 'Paused' then 4
                       else 5
                     end,
                     s.id desc
            limit 30
            """,
            OffsetDateTime.now(clock).minusMinutes(10))
        .stream()
        .map(IoTMonitorController::chargingRow)
        .toList();
  }

  /** Retrieves the newest telemetry events matching the normalized filters. */
  private List<Map<String, Object>> events(
      String deviceType, String eventType, String deviceCode, int limit) {
    return db.rows(
            """
            select id, event_id, device_type, device_code, event_type, source,
                   occurred_at, processed_at, processing_status, payload::text as payload_text
            from telemetry_events
            where (?::varchar is null or device_type = ?)
              and (?::varchar is null or event_type = ?)
              and (?::varchar is null or lower(device_code) like lower(?))
            order by id desc
            limit ?
            """,
            deviceType,
            deviceType,
            eventType,
            eventType,
            deviceCode,
            deviceCode == null ? null : "%" + deviceCode.trim() + "%",
            limit)
        .stream()
        .map(this::eventRow)
        .toList();
  }

  /** Converts a charging query row into its public response representation. */
  private static Map<String, Object> chargingRow(Map<String, Object> row) {
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("sessionId", row.get("session_id"));
    result.put("code", row.get("code"));
    result.put("status", row.get("status"));
    result.put("requestSource", row.get("request_source"));
    result.put("terminationReason", row.get("termination_reason"));
    result.put("vehicleId", row.get("vehicle_id"));
    result.put("vehicleCode", row.get("vehicle_code"));
    result.put("vehicleStatus", row.get("vehicle_status"));
    result.put("batteryLevel", row.get("battery_level"));
    result.put("hubCode", row.get("hub_code"));
    result.put("hubName", row.get("hub_name"));
    result.put("pointCode", row.get("point_code"));
    result.put("cableConnected", row.get("cable_connected"));
    result.put("currentPowerKw", row.get("current_power_kw"));
    result.put("scheduledStartTime", Db.time(row.get("scheduled_start_time")));
    result.put("scheduledEndTime", Db.time(row.get("scheduled_end_time")));
    result.put("endedAt", Db.time(row.get("ended_at")));
    return result;
  }

  /** Converts a telemetry query row into its public response representation. */
  private Map<String, Object> eventRow(Map<String, Object> row) {
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("id", row.get("id"));
    result.put("eventId", row.get("event_id"));
    result.put("deviceType", row.get("device_type"));
    result.put("deviceCode", row.get("device_code"));
    result.put("eventType", row.get("event_type"));
    result.put("source", row.get("source"));
    result.put("occurredAt", Db.time(row.get("occurred_at")));
    result.put("processedAt", Db.time(row.get("processed_at")));
    result.put("processingStatus", row.get("processing_status"));
    result.put("payload", parsePayload(row.get("payload_text")));
    return result;
  }

  /** Returns a parsed JSON object, or an empty object for missing or invalid payloads. */
  private Map<?, ?> parsePayload(Object payloadText) {
    if (payloadText == null) {
      return Map.of();
    }

    try {
      Map<?, ?> payload = json.read(payloadText.toString(), Map.class);
      return payload == null ? Map.of() : payload;
    } catch (Exception ignored) {
      return Map.of();
    }
  }

  /** Trims a filter and treats null or blank values as an absent filter. */
  private static String normalizeFilter(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
