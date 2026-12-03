package com.room209.semh.service;

import static com.room209.semh.common.Db.*;

import com.room209.semh.api.dto.monitoring.MonitoringResponse;
import com.room209.semh.api.dto.monitoring.MonitoringResponse.*;
import com.room209.semh.common.*;
import com.room209.semh.domain.policy.MetricsPolicy;
import com.room209.semh.domain.policy.MetricsPolicy.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class MonitoringService {
  private final Db db;
  private final MetricsPolicy metrics;
  private final Clock clock;
  private final Duration freshness;

  public MonitoringService(
      Db db,
      MetricsPolicy metrics,
      Clock clock,
      @Value("${semh.freshness:PT10M}") Duration freshness) {
    this.db = db;
    this.metrics = metrics;
    this.clock = clock;
    this.freshness = freshness;
  }

  public MonitoringResponse overview(Long selectedHub) {
    var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    var config = db.row("select * from system_configs where id=1");
    List<HubSummary> summaries = new ArrayList<>();
    for (var h :
        db.rows(
            "select * from hubs where (?::bigint is null or id=?) order by id",
            selectedHub,
            selectedHub)) {
      long hub = id(h, "id");
      var parking =
          db.rows(
              "select p.*,v.id as occupying_vehicle_id,v.current_hub_id as vehicle_hub from"
                  + " parking_spaces p left join vehicles v on v.current_parking_space_id=p.id"
                  + " where p.hub_id=? order by p.id",
              hub);
      var points = db.rows("select * from charging_points where hub_id=? order by id", hub);
      var up =
          parking.stream()
              .filter(r ->
                  r.get("readiness").equals("VERIFIED") && !r.get("status").equals("OutOfService"))
              .toList();
      var uc =
          points.stream()
              .filter(r ->
                  r.get("readiness").equals("VERIFIED") && !r.get("status").equals("OutOfService"))
              .toList();
      var pq = quality(up, "last_updated_at", now);
      var cq = quality(uc, "last_telemetry_at", now);
      for (var p : up)
        if ((p.get("status").equals("Occupied") && p.get("occupying_vehicle_id") == null)
            || (p.get("occupying_vehicle_id") != null
                && (!p.get("status").equals("Occupied")
                    || !Objects.equals(p.get("vehicle_hub"), p.get("hub_id")))))
          pq = DataQuality.INCONSISTENT_DATA;
      if (db.count(
              "select count(*) from vehicles v join parking_spaces p on"
                  + " p.id=v.current_parking_space_id where p.hub_id=? and p.status<>'OutOfService'"
                  + " and (p.status<>'Occupied' or v.current_hub_id is"
                  + " distinct from p.hub_id)",
              hub)
          > 0) pq = DataQuality.INCONSISTENT_DATA;
      for (var p : uc)
        if ((p.get("status").equals("Available") && Boolean.TRUE.equals(p.get("cable_connected")))
            || (p.get("status").equals("Occupied")
                && !Boolean.TRUE.equals(p.get("cable_connected"))))
          cq = DataQuality.INCONSISTENT_DATA;
      if (!h.get("operational_status").equals("ACTIVE")) {
        up = List.of();
        uc = List.of();
      }
      long op = up.stream().filter(r -> r.get("status").equals("Occupied")).count();
      long oc =
          uc.stream().filter(r -> Set.of("Reserved", "Occupied").contains(r.get("status"))).count();
      var a = metric(op, up.size(), pq);
      var c = metric(oc, uc.size(), cq);
      BigDecimal power =
          cq == DataQuality.VALID
              ? uc.stream()
                  .map(r -> decimal(r, "current_power_kw"))
                  .reduce(BigDecimal.ZERO, BigDecimal::add)
              : null;
      summaries.add(
          new HubSummary(
              hub,
              hub,
              h.get("code").toString(),
              h.get("name").toString(),
              h.get("operational_status").toString(),
              "SIMULATED",
              time(h.get("last_telemetry_at")),
              a,
              c,
              parking.stream().filter(r -> r.get("status").equals("Reserved")).count(),
              parking.size() - up.size(),
              points.size() - uc.size(),
              power,
              decimal(h, "max_power_limit_kw"),
              db
                  .rows(
                      "select * from operational_alerts where hub_id=? and status='OPEN' order by"
                          + " id",
                      hub)
                  .stream()
                  .map(Views::alert)
                  .toList()));
    }
    if (selectedHub != null && summaries.isEmpty())
      db.row("select id from hubs where id=?", selectedHub);
    return new MonitoringResponse(now, id(config, "config_version"), summaries);
  }

  private Metric metric(long occupied, long usable, DataQuality q) {
    var result = metrics.calculateOccupancy(new OccupancyInput(occupied, usable, q));
    return new Metric(
        occupied,
        usable,
        result.percent(),
        result.reason() == null ? null : result.reason().name(),
        q.name());
  }

  private DataQuality quality(List<Map<String, Object>> rows, String field, OffsetDateTime now) {
    for (var r : rows) {
      var t = time(r.get(field));
      if (t == null) return DataQuality.MISSING_DATA;
      if (t.isAfter(now.plusSeconds(5))) return DataQuality.INCONSISTENT_DATA;
      if (t.plus(freshness).isBefore(now)) return DataQuality.STALE_DATA;
    }
    return DataQuality.VALID;
  }

  public HubResources resources(long hub) {
    db.row("select id from hubs where id=?", hub);
    return new HubResources(
        hub,
        OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
        decorate(
            db.rows("select * from vehicles where current_hub_id=? order by code", hub).stream()
                .map(Views::vehicle)
                .toList(),
            "VEHICLE"),
        db.rows("select * from parking_spaces where hub_id=? order by code", hub).stream()
            .map(r -> Views.select(r, "id", "id", "code", "code", "status", "status", "readiness", "readiness", "resourceVersion", "resource_version", "allocationVersion", "allocation_version"))
            .toList(),
        decorate(
            db.rows(
                "select cp.*, v.code connected_vehicle_code, v.battery_level connected_vehicle_battery"
                    + " from charging_points cp left join vehicles v on v.id=cp.connected_vehicle_id"
                    + " where cp.hub_id=? order by cp.code",
                hub)
                .stream()
                .map(Views::point)
                .toList(),
            "CHARGING_POINT"),
        db
            .rows(
                "select s.*, v.code vehicle_code, vt.name vehicle_model, v.battery_level current_battery_level"
                    + " from charging_sessions s join vehicles v on v.id=s.vehicle_id left join vehicle_types vt on vt.id=v.vehicle_type_id"
                    + " where s.hub_id=? order by s.queued_at,s.id",
                hub)
            .stream()
            .map(Views::session)
            .toList(),
        db.rows(
            "select id,resource_type,resource_id,start_time,end_time,status,version from"
                + " resource_allocations where status='ACTIVE' and ((resource_type='CHARGING_POINT'"
                + " and resource_id in(select id from charging_points where hub_id=?)) or"
                + " (resource_type='PARKING_SPACE' and resource_id in(select id from parking_spaces"
                + " where hub_id=?)) or (resource_type='VEHICLE' and resource_id in(select id from"
                + " vehicles where current_hub_id=?))) order by start_time,id",
            hub,
            hub,
            hub));
  }

  private List<Map<String, Object>> decorate(List<Map<String, Object>> resources, String type) {
    var now = OffsetDateTime.now(clock);
    for (var r : resources) {
      var observed = time(r.get("observedAt"));
      r.put(
          "dataQuality",
          observed == null
              ? "MISSING_DATA"
              : observed.plus(freshness).isBefore(now)
                  ? "STALE_DATA"
                  : observed.isAfter(now.plusSeconds(5)) ? "INCONSISTENT_DATA" : "VALID");
      var sources =
          db.rows(
              "select source from telemetry_events where device_type=? and device_code=? and"
                  + " processing_status='APPLIED' order by occurred_at desc,id desc limit 1",
              type,
              r.get("code"));
      r.put("source", sources.isEmpty() ? "SIMULATED" : sources.getFirst().get("source"));
    }
    return resources;
  }
}
