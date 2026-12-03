package com.room209.semh.service;

import static com.room209.semh.common.Db.*;

import com.room209.semh.api.dto.common.PageResponse;
import com.room209.semh.api.dto.incident.IncidentRequest;
import com.room209.semh.common.*;
import com.room209.semh.security.CurrentUser.Actor;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class IncidentService {
  private final Db db;
  private final Json json;
  private final Clock clock;
  private final CommandService commands;
  private final AuditService audit;
  private final ChargingService charging;
  private final ResourceAllocationService allocation;

  public IncidentService(
      Db db,
      Json json,
      Clock clock,
      CommandService commands,
      AuditService audit,
      ChargingService charging,
      ResourceAllocationService allocation) {
    this.db = db;
    this.json = json;
    this.clock = clock;
    this.commands = commands;
    this.audit = audit;
    this.charging = charging;
    this.allocation = allocation;
  }

  public Map<String, Object> get(long id) {
    var r =
        db.row(
            "select i.*, h.code as hub_code, h.name as hub_name, v.code as vehicle_code, vt.name as vehicle_model, cp.code as charging_point_code "
                + "from incidents i "
                + "join hubs h on h.id = i.hub_id "
                + "left join vehicles v on v.id = i.vehicle_id "
                + "left join vehicle_types vt on vt.id = v.vehicle_type_id "
                + "left join charging_points cp on cp.id = i.charging_point_id "
                + "where i.id=?",
            id);
    var view =
        Views.select(
            r,
            "id",
            "id",
            "code",
            "code",
            "hubId",
            "hub_id",
            "hubCode",
            "hub_code",
            "hubName",
            "hub_name",
            "deviceType",
            "device_type",
            "vehicleId",
            "vehicle_id",
            "vehicleCode",
            "vehicle_code",
            "vehicleModel",
            "vehicle_model",
            "chargingPointId",
            "charging_point_id",
            "chargingPointCode",
            "charging_point_code",
            "errorCode",
            "error_code",
            "severity",
            "severity",
            "status",
            "status",
            "description",
            "description",
            "handledByOperatorId",
            "handled_by_operator_id",
            "acknowledgedAt",
            "acknowledged_at",
            "occurredAt",
            "occurred_at",
            "resolvedAt",
            "resolved_at",
            "resolutionNote",
            "resolution_note",
            "slaAlertedAt",
            "sla_alerted_at",
            "version",
            "version");
    view.put(
        "diagnostic",
        r.get("diagnostic_payload") == null
            ? null
            : json.read(r.get("diagnostic_payload").toString()));
    view.put(
        "maintenance",
        r.get("maintenance_payload") == null
            ? null
            : json.read(r.get("maintenance_payload").toString()));
    return view;
  }

  @Transactional(readOnly = true)
  public Object list(Long hub, String severity, String status, int page, int size) {
    return PageResponse.of(
        db
            .rows(
                "select id from incidents where (?::bigint is null or hub_id=?) and (?::varchar is"
                    + " null or severity=?) and (?::varchar is null or status=?) order by case"
                    + " severity when 'CRITICAL' then 0 when 'HIGH' then 1 when 'MEDIUM' then 2"
                    + " else 3 end,occurred_at,id",
                hub,
                hub,
                severity,
                severity,
                status,
                status)
            .stream()
            .map(r -> get(id(r, "id")))
            .toList(),
        page,
        size);
  }

  @Transactional
  public Object report(Actor actor, IncidentRequest r) {
    return commands.execute(
        actor.id(),
        "INCIDENT_REPORT",
        r.commandId(),
        r,
        () ->
            fault(
                actor.id(),
                r.deviceType(),
                r.resourceId(),
                r.errorCode(),
                r.severity(),
                r.description()));
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public Object fault(
      Long actor, String type, long resource, String error, String severity, String description) {
    db.lockNetwork();
    String table = ResourceAllocationService.table(type);
    check(!type.equals("PARKING_SPACE"), "INVALID_TARGET", "Sai đối tượng sự cố");
    var device = db.row("select * from " + table + " where id=? for update", resource);
    Object hub = device.get(type.equals("VEHICLE") ? "current_hub_id" : "hub_id");
    if (hub == null && type.equals("VEHICLE")) {
      var trips =
          db.rows(
              "select start_hub_id from trips where vehicle_id=? and status='Active' order by id"
                  + " desc limit 1",
              resource);
      if (!trips.isEmpty()) hub = trips.getFirst().get("start_hub_id");
    }
    check(hub != null, "POSITION_UNKNOWN", "Chưa xác định Hub thiết bị");
    var existing =
        db.rows(
            "select id from incidents where device_type=? and "
                + (type.equals("VEHICLE") ? "vehicle_id" : "charging_point_id")
                + "=? and error_code=? and status in('OPEN','ESCALATED')",
            type,
            resource,
            error);
    if (!existing.isEmpty()) return get(id(existing.getFirst(), "id"));
    db.jdbc.update(
        "update "
            + table
            + " set status='OutOfService',status_reason=?,resource_version=resource_version+1"
            + (type.equals("CHARGING_POINT") ? ",current_power_kw=0" : "")
            + " where id=?",
        error,
        resource);
    charging.interrupt(type, resource);
    if (type.equals("VEHICLE") && device.get("status").equals("Reserved"))
      replaceReservation(device);

    String finalDescription = description;
    if (description == null || description.isBlank() || description.startsWith("Sự cố VEHICLE_BREAKDOWN") || description.startsWith("Sự cố CHARGING_POINT_FAULT")) {
      String deviceCode = String.valueOf(device.get("code"));
      if (type.equals("VEHICLE")) {
        finalDescription = "Phương tiện " + deviceCode + " phát sinh sự cố kỹ thuật (" + error + "), hệ thống tự động khóa xe chuyển OutOfService.";
      } else {
        finalDescription = "Cổng sạc " + deviceCode + " phát sinh sự cố điện (" + error + "), hệ thống tự động ngắt nguồn cấp.";
      }
    }

    long id =
        db.jdbc.queryForObject(
            "insert into"
                + " incidents(code,hub_id,vehicle_id,charging_point_id,device_type,error_code,severity,description,occurred_at)"
                + " values (?,?,?,?,?,?,?,?,?) returning id",
            Long.class,
            "INC-" + UUID.randomUUID().toString().substring(0, 20),
            hub,
            type.equals("VEHICLE") ? resource : null,
            type.equals("CHARGING_POINT") ? resource : null,
            type,
            error,
            severity,
            finalDescription,
            OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
    var result = get(id);
    audit.record(actor, "INCIDENT_REPORTED", "UC19", "INCIDENT", id, error, null, result);
    audit.notifyAfterCommit("INCIDENT_OPEN", id);
    return result;
  }

  private void replaceReservation(Map<String, Object> broken) {
    for (var r :
        db.rows(
            "select * from reservations where vehicle_id=? and status='Confirmed' for update",
            broken.get("id"))) {
      Map<String, Object> replacement = null;
      var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
      for (var v :
          db.rows(
              "select * from vehicles where current_hub_id=? and id<>? and status='Available' and"
                  + " ownership_type='SHARED' and battery_level>=25 and vehicle_type_id=? order by"
                  + " id for update",
              broken.get("current_hub_id"),
              broken.get("id"),
              broken.get("vehicle_type_id"))) {
        if (v.get("active_hold_id") == null
            && !Boolean.TRUE.equals(v.get("cable_connected"))
            && v.get("readiness").equals("VERIFIED")
            && v.get("last_telemetry_at") != null
            && !time(v.get("last_telemetry_at")).plusMinutes(10).isBefore(now)
            && !allocation.overlap("VEHICLE", id(v, "id"), now, time(r.get("end_time")), null)) {
          replacement = v;
          break;
        }
      }
      allocation.finish(id(r, "allocation_id"), id(r, "user_id"), "RELEASED");
      if (replacement == null) {
        db.jdbc.update(
            "update reservations set status='Cancelled',cancelled_at=?,version=version+1 where"
                + " id=?",
            now,
            r.get("id"));
      } else {
        long aid =
            allocation.allocate(
                allocation.current("VEHICLE", id(replacement, "id")),
                id(r, "user_id"),
                "UC06",
                id(r, "id"),
                now,
                time(r.get("end_time")),
                null);
        var a = db.row("select hold_id from resource_allocations where id=?", aid);
        db.jdbc.update(
            "update vehicles set"
                + " status='Reserved',held_by_user_id=?,active_hold_id=?,resource_version=resource_version+1"
                + " where id=?",
            r.get("user_id"),
            a.get("hold_id"),
            replacement.get("id"));
        db.jdbc.update(
            "update reservations set vehicle_id=?,allocation_id=?,version=version+1 where id=?",
            replacement.get("id"),
            aid,
            r.get("id"));
      }
      db.jdbc.update(
          "update vehicles set"
              + " active_hold_id=null,held_by_user_id=null,resource_version=resource_version+1"
              + " where id=?",
          broken.get("id"));
      audit.record(
          null,
          replacement == null ? "FAULT_CANCEL_RESERVATION" : "FAULT_REASSIGN",
          "UC19",
          "RESERVATION",
          r.get("id"),
          "DEVICE_FAULT",
          map("vehicleId", broken.get("id")),
          replacement == null ? null : map("vehicleId", replacement.get("id")));
      audit.notifyAfterCommit("RESERVATION_FAULT", r.get("id"));
    }
  }

  @Transactional
  public Object act(Actor actor, long incident, String action, IncidentRequest.Action r) {
    return commands.execute(
        actor.id(),
        "INCIDENT_" + action,
        r.commandId(),
        map("incidentId", incident, "request", r),
        () -> {
          db.lockNetwork();
          var i = db.row("select * from incidents where id=? for update", incident);
          version(i, "version", r.expectedVersion());
          check(!i.get("status").equals("RESOLVED"), "INCIDENT_RESOLVED", "Sự cố đã giải quyết");
          var before = get(incident);
          var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
          switch (action) {
            case "acknowledge" ->
                db.jdbc.update(
                    "update incidents set"
                        + " acknowledged_at=coalesce(acknowledged_at,?),handled_by_operator_id=coalesce(handled_by_operator_id,?),version=version+1"
                        + " where id=?",
                    now,
                    actor.id(),
                    incident);
            case "diagnose" -> {
              boolean pass =
                  !i.get("error_code")
                      .toString()
                      .toUpperCase()
                      .matches(".*(HARDWARE|PERMANENT|CABLE_BROKEN).*");
              db.jdbc.update(
                  "update incidents set diagnostic_payload=?::jsonb,version=version+1 where id=?",
                  json.write(
                      map(
                          "passed",
                          pass,
                          "source",
                          "SIMULATED_DIAGNOSTICS",
                          "checkedAt",
                          now,
                          "checkedBy",
                          actor.id(),
                          "reason",
                          r.reason())),
                  incident);
            }
            case "escalate" -> {
              check(
                  r.team() != null
                      && !r.team().isBlank()
                      && r.eta() != null
                      && r.eta().isAfter(now),
                  "MAINTENANCE_REQUIRED",
                  "Cần đội bảo trì và ETA tương lai");
              db.jdbc.update(
                  "update incidents set"
                      + " status='ESCALATED',handled_by_operator_id=?,acknowledged_at=coalesce(acknowledged_at,?),maintenance_payload=?::jsonb,version=version+1"
                      + " where id=?",
                  actor.id(),
                  now,
                  json.write(
                      map(
                          "workOrder",
                          "WO-" + incident,
                          "team",
                          r.team(),
                          "eta",
                          r.eta(),
                          "reason",
                          r.reason())),
                  incident);
            }
            case "resolve" -> {
              check(
                  i.get("diagnostic_payload") != null
                      && Boolean.TRUE.equals(
                          json.object(i.get("diagnostic_payload")).get("passed")),
                  "DIAGNOSTIC_REQUIRED",
                  "Chẩn đoán chưa đạt");
              db.jdbc.update(
                  "update incidents set"
                      + " status='RESOLVED',handled_by_operator_id=?,acknowledged_at=coalesce(acknowledged_at,?),resolved_at=?,resolution_note=?,version=version+1"
                      + " where id=?",
                  actor.id(),
                  now,
                  now,
                  r.reason(),
                  incident);
              restore(i);
            }
            default -> throw new IllegalArgumentException("Unknown incident action");
          }
          var result = get(incident);
          audit.record(
              actor.id(),
              "INCIDENT_" + action.toUpperCase(),
              "UC19",
              "INCIDENT",
              incident,
              r.reason(),
              before,
              result);
          audit.notifyAfterCommit("INCIDENT_CHANGED", incident);
          return result;
        });
  }

  private void restore(Map<String, Object> i) {
    boolean vehicle = i.get("device_type").equals("VEHICLE");
    long rid = id(i, vehicle ? "vehicle_id" : "charging_point_id");
    String column = vehicle ? "vehicle_id" : "charging_point_id";
    if (db.count(
            "select count(*) from incidents where "
                + column
                + "=? and status in('OPEN','ESCALATED')",
            rid)
        > 0) return;
    if (vehicle) {
      var v = db.row("select * from vehicles where id=? for update", rid);
      String status =
          db.count("select count(*) from trips where vehicle_id=? and status='Active'", rid) > 0
              ? "InUse"
              : v.get("active_hold_id") != null
                  ? "Reserved"
                  : Boolean.TRUE.equals(v.get("cable_connected"))
                          || v.get("battery_level") == null
                          || ((Number) v.get("battery_level")).intValue() <= 15
                      ? "WaitingForCharge"
                      : "Available";
      db.jdbc.update(
          "update vehicles set"
              + " status=?,status_reason='RECOVERED',resource_version=resource_version+1 where"
              + " id=?",
          status,
          rid);
    } else {
      var p = db.row("select * from charging_points where id=? for update", rid);
      db.jdbc.update(
          "update charging_points set"
              + " status=?,current_power_kw=0,status_reason='RECOVERED',held_session_id=case when"
              + " cable_connected then held_session_id else null"
              + " end,resource_version=resource_version+1 where id=?",
          Boolean.TRUE.equals(p.get("cable_connected")) ? "Occupied" : "Available",
          rid);
    }
  }

  @Transactional
  public void evaluateSla() {
    db.lockNetwork();
    var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    for (var i :
        db.rows(
            "update incidents set sla_alerted_at=?,version=version+1 where severity='CRITICAL' and"
                + " status<>'RESOLVED' and acknowledged_at is null and sla_alerted_at is null and"
                + " occurred_at<=? returning id",
            now,
            now.minusMinutes(3))) {
      audit.record(
          null,
          "CRITICAL_SLA_EXCEEDED",
          "UC19",
          "INCIDENT",
          i.get("id"),
          "Operator acknowledgement overdue",
          null,
          null);
      audit.notifyAfterCommit("CRITICAL_SLA_EXCEEDED", i.get("id"));
    }
  }
}
