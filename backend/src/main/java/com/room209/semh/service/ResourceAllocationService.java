package com.room209.semh.service;

import static com.room209.semh.common.Db.*;

import com.room209.semh.api.dto.common.ResourceVersionRef;
import com.room209.semh.common.*;
import com.room209.semh.common.enums.*;
import com.room209.semh.domain.entity.*;
import com.room209.semh.domain.policy.ResourceEligibilityPolicy;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class ResourceAllocationService {
  private final Db db;
  private final Clock clock;
  @PersistenceContext private EntityManager entities;

  @org.springframework.beans.factory.annotation.Value("${semh.freshness:PT10M}")
  private Duration freshness;

  public ResourceAllocationService(Db db, Clock clock) {
    this.db = db;
    this.clock = clock;
  }

  public static String table(String type) {
    return switch (type) {
      case "VEHICLE" -> "vehicles";
      case "PARKING_SPACE" -> "parking_spaces";
      case "CHARGING_POINT" -> "charging_points";
      default -> throw new IllegalArgumentException("Unknown resource type");
    };
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public Map<String, Object> lock(ResourceVersionRef ref) {
    var row =
        db.row(
            "select * from " + table(ref.resourceType()) + " where id=? for update",
            ref.resourceId());
    version(row, "resource_version", ref.expectedResourceVersion());
    version(row, "allocation_version", ref.expectedAllocationVersion());
    return row;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public long allocate(
      ResourceVersionRef ref,
      long owner,
      String uc,
      Long reference,
      OffsetDateTime start,
      OffsetDateTime end,
      Long exclude) {
    check(
        start != null && end != null && start.isBefore(end),
        "INVALID_WINDOW",
        "Khoảng thời gian không hợp lệ");
    var r = lock(ref);
    check(
        "VERIFIED".equals(r.get("readiness")) && !r.get("status").equals("OutOfService"),
        "NOT_READY",
        "Tài nguyên chưa sẵn sàng");
    check(
        !overlap(ref.resourceType(), ref.resourceId(), start, end, exclude),
        "ALLOCATION_CONFLICT",
        "Lịch tài nguyên bị trùng");
    long id =
        db.jdbc.queryForObject(
            "insert into"
                + " resource_allocations(hold_id,resource_type,resource_id,owner_user_id,allocation_mode,source_use_case,reference_id,start_time,end_time)"
                + " values (?,?,?,?,?,?,?,?,?) returning id",
            Long.class,
            UUID.randomUUID().toString(),
            ref.resourceType(),
            ref.resourceId(),
            owner,
            start.isAfter(
                    OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS))
                ? "FUTURE"
                : "IMMEDIATE",
            uc,
            reference,
            start,
            end);
    db.jdbc.update(
        "update "
            + table(ref.resourceType())
            + " set allocation_version=allocation_version+1,resource_version=resource_version+1"
            + " where id=?",
        ref.resourceId());
    return id;
  }

  public boolean overlap(
      String type, long id, OffsetDateTime start, OffsetDateTime end, Long exclude) {
    return db.count(
            "select count(*) from resource_allocations where resource_type=? and resource_id=? and"
                + " status='ACTIVE' and start_time<? and end_time>? and (?::bigint is null or"
                + " id<>?)",
            type,
            id,
            end,
            start,
            exclude,
            exclude)
        > 0;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void finish(long allocation, long owner, String status) {
    check(
        Set.of("CONSUMED", "CANCELLED", "EXPIRED", "RELEASED").contains(status),
        "INVALID_ALLOCATION_STATUS",
        "Sai trạng thái cấp phát");
    var a = db.row("select * from resource_allocations where id=? for update", allocation);
    check(id(a, "owner_user_id") == owner, "HOLD_OWNER_MISMATCH", "Sai chủ quyền giữ");
    if (!a.get("status").equals("ACTIVE")) return;
    db.jdbc.update(
        "update resource_allocations set status=?,released_at=?,version=version+1 where id=?",
        status,
        OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
        allocation);
    db.jdbc.update(
        "update "
            + table(a.get("resource_type").toString())
            + " set allocation_version=allocation_version+1,resource_version=resource_version+1"
            + " where id=?",
        a.get("resource_id"));
  }

  public ResourceVersionRef current(String type, long id) {
    var r = db.row("select * from " + table(type) + " where id=? for update", id);
    return new ResourceVersionRef(
        type, id, Db.id(r, "resource_version"), Db.id(r, "allocation_version"));
  }

  /** DB01's typed UC29 contract delegates to the same locked allocation path as BE02. */
  public record AllocationCommand(
      AllocatableResourceType resourceType,
      Long resourceId,
      User ownerUser,
      AllocationMode mode,
      String sourceUseCase,
      OffsetDateTime startTime,
      OffsetDateTime endTime,
      Long expectedResourceVersion,
      Long expectedAllocationVersion,
      ConnectorType requiredConnector,
      Long referenceId) {
    public AllocationCommand(
        AllocatableResourceType type,
        Long id,
        User owner,
        AllocationMode mode,
        String uc,
        OffsetDateTime start,
        OffsetDateTime end,
        Long rv,
        Long av,
        ConnectorType connector) {
      this(type, id, owner, mode, uc, start, end, rv, av, connector, null);
    }
  }

  public record AllocationOutcome(
      ResourceAllocation allocation, Long newResourceVersion, Long newAllocationVersion) {}

  @Transactional(propagation = Propagation.MANDATORY)
  public AllocationOutcome checkAndAllocate(AllocationCommand cmd) {
    entities.flush();
    db.lockNetwork();
    check(
        cmd.resourceType() != null
            && cmd.resourceId() != null
            && cmd.ownerUser() != null
            && cmd.ownerUser().getId() != null
            && cmd.mode() != null,
        "INVALID_ALLOCATION",
        "Thiếu thông tin cấp phát");
    String type = cmd.resourceType().name();
    var ref =
        new ResourceVersionRef(
            type, cmd.resourceId(), cmd.expectedResourceVersion(), cmd.expectedAllocationVersion());
    var row = lock(ref);
    var now = db.now(clock);
    if (type.equals("VEHICLE")) {
      ResourceEligibilityPolicy.sharedVehicle(
          row, "UC18".equals(cmd.sourceUseCase()) ? 30 : 25, now, freshness);
      check(
          db.count(
                  "select count(*) from incidents where vehicle_id=? and status"
                      + " in('OPEN','ESCALATED')",
                  cmd.resourceId())
              == 0,
          "INCIDENT_BLOCKED",
          "Xe có sự cố");
    } else if (type.equals("PARKING_SPACE")) {
      check(
          cmd.mode() != AllocationMode.IMMEDIATE
              || (row.get("status").equals("Available")
                  && row.get("active_hold_id") == null
                  && db.count(
                          "select count(*) from vehicles where current_parking_space_id=?",
                          cmd.resourceId())
                      == 0),
          "RESOURCE_UNAVAILABLE",
          "Ô đỗ không trống");
    } else {
      ResourceEligibilityPolicy.ready(row, now, freshness);
      check(
          cmd.mode() != AllocationMode.IMMEDIATE
              || (row.get("status").equals("Available")
                  && !Boolean.TRUE.equals(row.get("cable_connected"))
                  && row.get("held_session_id") == null),
          "RESOURCE_UNAVAILABLE",
          "Cổng đang bận");
      if (cmd.mode() == AllocationMode.IMMEDIATE) {
        check(
            cmd.referenceId() != null
                && db.count(
                        "select count(*) from charging_sessions where id=? and charging_point_id=?"
                            + " and status='Scheduled'",
                        cmd.referenceId(),
                        cmd.resourceId())
                    == 1,
            "INVALID_SESSION_REFERENCE",
            "Cấp cổng tức thời cần phiên Scheduled đúng cổng");
      }
    }
    check(
        db.count(
                "select count(*) from hubs where id=? and operational_status='ACTIVE'",
                row.get("hub_id") == null ? row.get("current_hub_id") : row.get("hub_id"))
            == 1,
        "HUB_UNAVAILABLE",
        "Hub ngừng hoạt động");
    long aid =
        allocate(
            ref,
            cmd.ownerUser().getId(),
            cmd.sourceUseCase(),
            cmd.referenceId(),
            cmd.startTime(),
            cmd.endTime(),
            null);
    db.jdbc.update(
        "update resource_allocations set allocation_mode=? where id=?", cmd.mode().name(), aid);
    if (cmd.mode() == AllocationMode.IMMEDIATE) {
      var a = db.row("select * from resource_allocations where id=?", aid);
      if (type.equals("CHARGING_POINT"))
        db.jdbc.update(
            "update charging_points set"
                + " status='Reserved',held_session_id=?,port_ready_at=?,resource_version=resource_version+1"
                + " where id=?",
            cmd.referenceId(),
            now,
            cmd.resourceId());
      else
        db.jdbc.update(
            "update "
                + table(type)
                + " set status='Reserved',held_by_user_id=?,active_hold_id=?,resource_version=resource_version+1"
                + " where id=?",
            cmd.ownerUser().getId(),
            a.get("hold_id"),
            cmd.resourceId());
    }
    var result = entities.find(ResourceAllocation.class, aid);
    refreshResource(type, cmd.resourceId());
    var current = current(type, cmd.resourceId());
    return new AllocationOutcome(
        result, current.expectedResourceVersion(), current.expectedAllocationVersion());
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void releaseAllocation(Long allocationId, Long owner, AllocationStatus terminal) {
    entities.flush();
    db.lockNetwork();
    check(
        owner != null && terminal != null,
        "INVALID_RELEASE",
        "Cần chủ quyền giữ và trạng thái kết thúc");
    var a = db.row("select * from resource_allocations where id=? for update", allocationId);
    check(id(a, "owner_user_id") == owner, "HOLD_OWNER_MISMATCH", "Sai chủ quyền giữ");
    if (!a.get("status").equals("ACTIVE")) return;
    finish(allocationId, owner, terminal.name());
    String type = a.get("resource_type").toString();
    if (type.equals("CHARGING_POINT"))
      db.jdbc.update(
          "update charging_points set status='Available',held_session_id=null,port_ready_at=null"
              + " where id=? and status='Reserved' and not cable_connected and held_session_id=?",
          a.get("resource_id"),
          a.get("reference_id"));
    else
      db.jdbc.update(
          "update "
              + table(type)
              + " set status=case when status='Reserved' then 'Available' else status"
              + " end,active_hold_id=null,held_by_user_id=null where id=? and active_hold_id=?",
          a.get("resource_id"),
          a.get("hold_id"));
    var managed = entities.find(ResourceAllocation.class, allocationId);
    if (managed != null) entities.refresh(managed);
    refreshResource(type, id(a, "resource_id"));
  }

  private void refreshResource(String type, long id) {
    Class<?> entityType =
        switch (type) {
          case "VEHICLE" -> Vehicle.class;
          case "PARKING_SPACE" -> ParkingSpace.class;
          case "CHARGING_POINT" -> ChargingPoint.class;
          default -> throw new IllegalArgumentException("Unknown resource type");
        };
    Object entity = entities.find(entityType, id);
    if (entity != null) entities.refresh(entity);
  }
}
