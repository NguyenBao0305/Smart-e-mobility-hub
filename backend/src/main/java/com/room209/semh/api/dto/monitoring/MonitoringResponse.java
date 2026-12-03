package com.room209.semh.api.dto.monitoring;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.*;

public record MonitoringResponse(
    OffsetDateTime snapshotAt, Long configVersion, List<HubSummary> hubs) {
  public record Metric(
      long occupied, long usable, BigDecimal percent, String reason, String quality) {}

  public record HubSummary(
      long hubId,
      long id,
      String code,
      String name,
      String status,
      String source,
      OffsetDateTime observedAt,
      Metric parking,
      Metric charging,
      long reservedParkingCount,
      long unavailableParkingCount,
      long unavailableChargingCount,
      BigDecimal powerKw,
      BigDecimal maxPowerKw,
      List<Map<String, Object>> alerts) {}

  public record HubResources(
      long hubId,
      OffsetDateTime snapshotAt,
      List<Map<String, Object>> vehicles,
      List<Map<String, Object>> parkingSpaces,
      List<Map<String, Object>> chargingPoints,
      List<Map<String, Object>> sessions,
      List<Map<String, Object>> allocations) {}
}
