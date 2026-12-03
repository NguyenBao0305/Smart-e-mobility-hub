package com.room209.semh.common;

import java.util.*;

public final class Views {
  private Views() {}

  public static Map<String, Object> select(Map<String, Object> r, String... pairs) {
    var m = new LinkedHashMap<String, Object>();
    for (int i = 0; i < pairs.length; i += 2) {
      Object v = r.get(pairs[i + 1]);
      if (v instanceof java.sql.Timestamp) v = Db.time(v);
      m.put(pairs[i], v);
    }
    return m;
  }

  public static Map<String, Object> vehicle(Map<String, Object> r) {
    return select(
        r,
        "id",
        "id",
        "code",
        "code",
        "hubId",
        "current_hub_id",
        "parkingSpaceId",
        "current_parking_space_id",
        "ownershipType",
        "ownership_type",
        "status",
        "status",
        "readiness",
        "readiness",
        "statusReason",
        "status_reason",
        "batteryLevel",
        "battery_level",
        "needsCharging",
        "needs_charging",
        "cableConnected",
        "cable_connected",
        "observedAt",
        "last_telemetry_at",
        "resourceVersion",
        "resource_version",
        "allocationVersion",
        "allocation_version");
  }

  public static Map<String, Object> point(Map<String, Object> r) {
    return select(
        r,
        "id",
        "id",
        "code",
        "code",
        "hubId",
        "hub_id",
        "status",
        "status",
        "readiness",
        "readiness",
        "statusReason",
        "status_reason",
        "connectorType",
        "connector_type",
        "maxPowerKw",
        "max_power_kw",
        "currentPowerKw",
        "current_power_kw",
        "cableConnected",
        "cable_connected",
        "connectedVehicleId",
        "connected_vehicle_id",
        "connectedVehicleCode",
        "connected_vehicle_code",
        "connectedVehicleBattery",
        "connected_vehicle_battery",
        "heldSessionId",
        "held_session_id",
        "observedAt",
        "last_telemetry_at",
        "resourceVersion",
        "resource_version",
        "allocationVersion",
        "allocation_version");
  }

  public static Map<String, Object> session(Map<String, Object> r) {
    return select(
        r,
        "id", "id",
        "vehicleCode", "vehicle_code",
        "vehicleModel", "vehicle_model",
        "hubCode", "hub_code",
        "hubName", "hub_name",
        "pointCode", "point_code",
        "cableConnected", "cable_connected",
        "currentPowerKw", "current_power_kw",
        "batteryAtRequest", "battery_at_request",
        "currentBatteryLevel", "current_battery_level",
        "requestSource", "request_source",
        "connectionDeadline",
        "connection_deadline",
        "schedulingConfigVersion",
        "scheduling_config_version",
        "sessionId",
        "id",
        "code",
        "code",
        "hubId",
        "hub_id",
        "vehicleId",
        "vehicle_id",
        "chargingPointId",
        "charging_point_id",
        "status",
        "status",
        "priorityScore",
        "priority_score",
        "emergencyOverride",
        "is_emergency_override",
        "manualOverrideRank",
        "manual_override_rank",
        "overrideReason",
        "override_reason",
        "overrideExpiresAt",
        "override_expires_at",
        "scheduledStartTime",
        "scheduled_start_time",
        "scheduledEndTime",
        "scheduled_end_time",
        "actualStartedAt",
        "actual_started_at",
        "endedAt",
        "ended_at",
        "terminationReason",
        "termination_reason",
        "recoveryOfSessionId",
        "recovery_of_session_id",
        "version",
        "version");
  }

  public static Map<String, Object> alert(Map<String, Object> r) {
    return select(
        r,
        "id",
        "id",
        "hubId",
        "hub_id",
        "category",
        "resource_category",
        "status",
        "status",
        "percent",
        "occupancy_percent",
        "thresholdPercent",
        "threshold_percent",
        "mode",
        "evaluation_mode",
        "fallback",
        "is_fallback",
        "configVersion",
        "config_version",
        "createdAt",
        "created_at",
        "resolvedAt",
        "resolved_at",
        "lastEvaluatedAt",
        "last_evaluated_at");
  }
}
