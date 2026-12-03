package com.room209.semh.service;

import static com.room209.semh.common.Db.*;

import com.room209.semh.common.*;
import java.time.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class ReservationService {
  private final Db db;
  private final ResourceAllocationService allocation;
  private final Clock clock;
  private final AuditService audit;

  public ReservationService(
      Db db, ResourceAllocationService allocation, Clock clock, AuditService audit) {
    this.db = db;
    this.allocation = allocation;
    this.clock = clock;
    this.audit = audit;
  }

  /** UC06 guard/allocation path; no raw vehicle status injection. */
  @Transactional(propagation = Propagation.MANDATORY)
  public int createDemoDemand(long hub, int count) {
    db.lockNetwork();
    long user =
        id(
            db.row(
                "select id from users where role='Student' and status='Active' order by id limit"
                    + " 1"),
            "id");
    var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    int timeout =
        ((Number)
                db.row("select reservation_timeout_minutes from system_configs where id=1")
                    .get("reservation_timeout_minutes"))
            .intValue();
    int accepted = 0;
    for (var v :
        db.rows(
            "select * from vehicles where current_hub_id=? and ownership_type='SHARED' and"
                + " status='Available' and battery_level>=25 and readiness='VERIFIED' and not"
                + " cable_connected and active_hold_id is null order by id for update",
            hub)) {
      if (accepted >= count) break;
      if (v.get("last_telemetry_at") == null
          || time(v.get("last_telemetry_at")).plusMinutes(10).isBefore(now)
          || allocation.overlap("VEHICLE", id(v, "id"), now, now.plusMinutes(timeout), null)
          || db.count(
                  "select count(*) from incidents where vehicle_id=? and status"
                      + " in('OPEN','ESCALATED')",
                  v.get("id"))
              > 0) continue;
      long aid =
          allocation.allocate(
              allocation.current("VEHICLE", id(v, "id")),
              user,
              "UC06",
              null,
              now,
              now.plusMinutes(timeout),
              null);
      long rid =
          db.jdbc.queryForObject(
              "insert into"
                  + " reservations(code,user_id,hub_id,vehicle_id,allocation_id,reservation_type,start_time,end_time,expires_at)"
                  + " values (?,?,?,?,?,'VEHICLE_IMMEDIATE',?,?,?) returning id",
              Long.class,
              "RV-" + java.util.UUID.randomUUID().toString().substring(0, 20),
              user,
              hub,
              v.get("id"),
              aid,
              now,
              now.plusMinutes(timeout),
              now.plusMinutes(timeout));
      db.jdbc.update("update resource_allocations set reference_id=? where id=?", rid, aid);
      var hold = db.row("select hold_id from resource_allocations where id=?", aid);
      db.jdbc.update(
          "update vehicles set"
              + " status='Reserved',held_by_user_id=?,active_hold_id=?,resource_version=resource_version+1"
              + " where id=?",
          user,
          hold.get("hold_id"),
          v.get("id"));
      audit.record(
          user,
          "RESERVE_VEHICLE",
          "UC06",
          "RESERVATION",
          rid,
          "SIMULATED_DEMAND",
          null,
          map("vehicleId", v.get("id")));
      accepted++;
    }
    return accepted;
  }

  @Transactional
  public void expire(long id) {
    db.lockNetwork();
    var r = db.row("select * from reservations where id=? for update", id);
    if (!r.get("status").equals("Confirmed")
        || time(r.get("expires_at"))
            .isAfter(OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS)))
      return;
    allocation.finish(id(r, "allocation_id"), id(r, "user_id"), "EXPIRED");
    var hold =
        db.row("select hold_id from resource_allocations where id=?", r.get("allocation_id"));
    if (r.get("vehicle_id") != null)
      db.jdbc.update(
          "update vehicles set status=case when status='Reserved' then 'Available' else status"
              + " end,held_by_user_id=null,active_hold_id=null,resource_version=resource_version+1"
              + " where id=? and active_hold_id=?",
          r.get("vehicle_id"),
          hold.get("hold_id"));
    db.jdbc.update("update reservations set status='Expired',version=version+1 where id=?", id);
    audit.record(null, "EXPIRE", "UC11", "RESERVATION", id, null, null, null);
  }
}
