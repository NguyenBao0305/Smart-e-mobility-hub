package com.room209.semh.scheduler;

import com.room209.semh.api.dto.telemetry.TelemetryRequest;
import com.room209.semh.common.Db;
import com.room209.semh.common.enums.TelemetrySource;
import com.room209.semh.service.ChargingService;
import com.room209.semh.service.TelemetryService;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Emits simulated device telemetry while demo mode and demo testing are
 * enabled.
 */
@Component
@ConditionalOnProperty(name = "semh.jobs-enabled", havingValue = "true", matchIfMissing = true)
public class IoTDeviceSimulatorJob {
  private static final Logger log = LoggerFactory.getLogger(IoTDeviceSimulatorJob.class);
  private static final String EMITTER = "IOT_DEVICE_SIMULATOR";

  private final Db db;
  private final TelemetryService telemetry;
  private final ChargingService charging;
  private final Clock clock;
  private final String mode;
  private final int batteryStep;
  private final AtomicInteger tickCounter = new AtomicInteger();

  public IoTDeviceSimulatorJob(
      Db db,
      TelemetryService telemetry,
      ChargingService charging,
      Clock clock,
      @Value("${semh.mode:STANDARD}") String mode,
      @Value("${semh.iot-battery-step:1}") int batteryStep) {
    this.db = db;
    this.telemetry = telemetry;
    this.charging = charging;
    this.clock = clock;
    this.mode = mode;
    this.batteryStep = batteryStep;
  }

  /** Returns whether both simulator activation conditions are satisfied. */
  private boolean isSimulatorActive() {
    return "DEMO".equalsIgnoreCase(mode)
        && db.count(
            "select count(*) from system_configs where id=1 and testing_demo_enabled") == 1;
  }

  /** Exposes the current simulator status to monitoring clients. */
  public boolean isActive() {
    return isSimulatorActive();
  }

  /** Advances simulated connections, batteries, disconnections, and periodic heartbeats. */
  @Scheduled(fixedDelayString = "${semh.iot-sim-interval:1000}")
  public void simulateIoTStream() {
    if (!isSimulatorActive()) {
      return;
    }

    OffsetDateTime now = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);

    autoConnect(now);
    drainActiveTripBatteries();
    advanceBatteries();
    autoDisconnect(now);

    if (tickCounter.incrementAndGet() % 30 == 1) {
      emitHeartbeats();
    }
  }

  /**
   * Connects verified ports for scheduled sessions whose charging window has
   * started.
   */
  private void autoConnect(OffsetDateTime now) {
    for (var row : db.rows(
        """
            select s.id, s.vehicle_id, s.charging_point_id, p.code as point_code
            from charging_sessions s
            join vehicles v on v.id = s.vehicle_id
            join charging_points p on p.id = s.charging_point_id
            where s.status = 'Scheduled'
              and v.ownership_type = 'SHARED'
              and s.scheduled_start_time <= ?
              and s.scheduled_end_time > ?
              and p.readiness = 'VERIFIED'
              and p.status in ('Available', 'Reserved')
              and not p.cable_connected
            order by s.id
            """,
        now,
        now)) {
      try {
        OffsetDateTime ts = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
        Map<String, Object> payload = emitterPayload();
        payload.put("sessionId", Db.id(row, "id"));

        telemetry.process(
            null,
            new TelemetryRequest(
                "IOT-CONN-" + UUID.randomUUID(),
                "CHARGING_POINT",
                row.get("point_code").toString(),
                "CABLE_CONNECTED",
                ts,
                payload,
                TelemetrySource.SIMULATED));

        charging.reconcile(Db.id(row, "id"));
      } catch (Exception e) {
        log.warn("Simulated connection failed for session {}", row.get("id"), e);
      }
    }
  }

  /**
   * Simulates driving battery consumption (-1% per second) for vehicles currently
   * in an active trip and not plugged in.
   */
  private void drainActiveTripBatteries() {
    for (var row : db.rows(
        """
            select t.id as trip_id, v.code as vehicle_code, v.battery_level
            from trips t
            join vehicles v on v.id = t.vehicle_id
            where t.status = 'Active'
              and v.status = 'InUse'
              and not v.cable_connected
              and v.battery_level is not null
              and v.battery_level > 0
            order by t.id
            """)) {
      try {
        int cur = ((Number) row.get("battery_level")).intValue();
        int next = (int) Math.max(0L, (long) cur - Math.max(1, batteryStep));
        OffsetDateTime ts = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);

        Map<String, Object> payload = emitterPayload();
        payload.put("batteryLevel", next);
        payload.put("tripId", Db.id(row, "trip_id"));

        telemetry.process(
            null,
            new TelemetryRequest(
                "IOT-DRAIN-" + UUID.randomUUID(),
                "VEHICLE",
                row.get("vehicle_code").toString(),
                "BATTERY_UPDATE",
                ts,
                payload,
                TelemetrySource.SIMULATED));
      } catch (Exception e) {
        log.warn("Simulated battery drain failed for trip {}", row.get("trip_id"), e);
      }
    }
  }

  /**
   * Advances active vehicle batteries and immediately reconciles fully charged
   * sessions.
   */
  private void advanceBatteries() {
    for (var row : db.rows(
        """
            select s.id as session_id, v.code as vehicle_code,
                   v.battery_level, p.current_power_kw
            from charging_sessions s
            join vehicles v on v.id = s.vehicle_id
            join charging_points p on p.id = s.charging_point_id
            where s.status = 'Active'
              and v.battery_level is not null
              and v.battery_level < 100
            order by s.id
            """)) {
      try {
        int cur = ((Number) row.get("battery_level")).intValue();
        int next = (int) Math.min(100L, (long) cur + Math.max(1, batteryStep));
        OffsetDateTime ts = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);

        Map<String, Object> payload = emitterPayload();
        payload.put("batteryLevel", next);
        payload.put("sessionId", Db.id(row, "session_id"));
        putIfPresent(payload, "powerKw", row.get("current_power_kw"));

        telemetry.process(
            null,
            new TelemetryRequest(
                "IOT-BAT-" + UUID.randomUUID(),
                "VEHICLE",
                row.get("vehicle_code").toString(),
                "BATTERY_UPDATE",
                ts,
                payload,
                TelemetrySource.SIMULATED));

        if (next >= 100) {
          charging.reconcile(Db.id(row, "session_id"));
        }
      } catch (Exception e) {
        log.warn("Simulated battery update failed for session {}", row.get("session_id"), e);
      }
    }
  }

  /**
   * Disconnects idle cables after any held terminal session has passed the grace
   * period.
   */
  private void autoDisconnect(OffsetDateTime now) {
    for (var row : db.rows(
        """
            select p.id, p.code as point_code, p.held_session_id,
                   v.code as vehicle_code, v.battery_level
            from charging_points p
            left join vehicles v on v.id = p.connected_vehicle_id
            where p.cable_connected = true
              and p.current_power_kw = 0
              and not exists (
                select 1
                from charging_sessions s
                where s.charging_point_id = p.id
                  and s.status in ('Active', 'Paused')
              )
              and (
                p.held_session_id is null
                or exists (
                  select 1
                  from charging_sessions s2
                  where s2.id = p.held_session_id
                    and s2.status in ('Completed', 'Expired', 'Cancelled', 'InterruptedByFault')
                    and (s2.ended_at is null or s2.ended_at <= ?)
                )
              )
            order by p.id
            """,
        now.minusSeconds(3))) {
      try {
        OffsetDateTime ts = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reason", "AUTO_UNPLUG_COMPLETED");
        if (row.get("vehicle_code") != null) {
          payload.put("vehicleCode", row.get("vehicle_code").toString());
        }
        putIfPresent(payload, "batteryLevel", row.get("battery_level"));
        payload.put("emitter", EMITTER);

        telemetry.process(
            null,
            new TelemetryRequest(
                "IOT-DISC-" + UUID.randomUUID(),
                "CHARGING_POINT",
                row.get("point_code").toString(),
                "CABLE_DISCONNECTED",
                ts,
                payload,
                TelemetrySource.SIMULATED));
      } catch (Exception e) {
        log.warn("Simulated disconnection failed for charging point {}", row.get("id"), e);
      }
    }
  }

  /**
   * Emits periodic heartbeats for active hubs and occupied or reserved verified
   * ports.
   */
  private void emitHeartbeats() {
    for (var row : db.rows("select code from hubs where operational_status = 'ACTIVE' order by id")) {
      try {
        Map<String, Object> payload = emitterPayload();
        payload.put("kind", "HUB_HEARTBEAT");
        emitHeartbeat("HUB", row.get("code").toString(), payload);
      } catch (Exception e) {
        log.warn("Simulated heartbeat failed for hub {}", row.get("code"), e);
      }
    }

    for (var row : db.rows(
        """
            select code, status, current_power_kw
            from charging_points
            where readiness = 'VERIFIED'
              and status in ('Available', 'Occupied', 'Reserved')
            order by id
            """)) {
      try {
        Map<String, Object> payload = emitterPayload();
        putIfPresent(payload, "portStatus", row.get("status"));
        putIfPresent(payload, "powerKw", row.get("current_power_kw"));
        emitHeartbeat("CHARGING_POINT", row.get("code").toString(), payload);
      } catch (Exception e) {
        log.warn("Simulated heartbeat failed for charging point {}", row.get("code"), e);
      }
    }

    for (var row : db.rows(
        """
            select code, status, battery_level
            from vehicles
            where readiness = 'VERIFIED'
              and status in ('Available', 'Reserved', 'InUse', 'WaitingForCharge', 'Charging')
            order by id
            """)) {
      try {
        Map<String, Object> payload = emitterPayload();
        putIfPresent(payload, "vehicleStatus", row.get("status"));
        putIfPresent(payload, "batteryLevel", row.get("battery_level"));
        emitHeartbeat("VEHICLE", row.get("code").toString(), payload);
      } catch (Exception e) {
        log.warn("Simulated heartbeat failed for vehicle {}", row.get("code"), e);
      }
    }

    for (var row : db.rows(
        """
            select code, status
            from parking_spaces
            where readiness = 'VERIFIED'
              and status in ('Available', 'Occupied', 'Reserved')
            order by id
            """)) {
      try {
        Map<String, Object> payload = emitterPayload();
        putIfPresent(payload, "spaceStatus", row.get("status"));
        emitHeartbeat("PARKING_SPACE", row.get("code").toString(), payload);
      } catch (Exception e) {
        log.warn("Simulated heartbeat failed for parking space {}", row.get("code"), e);
      }
    }
  }

  /**
   * Sends a heartbeat with a fresh event identifier and microsecond timestamp.
   */
  private void emitHeartbeat(
      String deviceType, String deviceCode, Map<String, Object> payload) {
    OffsetDateTime ts = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    telemetry.process(
        null,
        new TelemetryRequest(
            "IOT-HB-" + UUID.randomUUID(),
            deviceType,
            deviceCode,
            "STATE_HEARTBEAT",
            ts,
            payload,
            TelemetrySource.SIMULATED));
  }

  /** Creates a mutable payload identifying this simulator as its emitter. */
  private static Map<String, Object> emitterPayload() {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("emitter", EMITTER);
    return payload;
  }

  /** Omits null measurements so TelemetryRequest can safely copy the payload. */
  private static void putIfPresent(Map<String, Object> payload, String key, Object value) {
    if (value != null) {
      payload.put(key, value);
    }
  }
}
