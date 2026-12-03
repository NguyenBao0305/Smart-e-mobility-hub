package com.room209.semh.service;

import static com.room209.semh.common.Db.*;

import com.room209.semh.api.dto.common.*;
import com.room209.semh.api.dto.dispatch.DispatchRequest;
import com.room209.semh.common.*;
import com.room209.semh.domain.policy.ResourceEligibilityPolicy;
import com.room209.semh.security.CurrentUser.Actor;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class DispatchService {
  private final Db db;
  private final ResourceAllocationService allocation;
  private final CommandService commands;
  private final AuditService audit;
  private final Clock clock;
  private final Duration freshness;

  public DispatchService(
      Db db,
      ResourceAllocationService allocation,
      CommandService commands,
      AuditService audit,
      Clock clock,
      @Value("${semh.freshness:PT10M}") Duration freshness) {
    this.db = db;
    this.allocation = allocation;
    this.commands = commands;
    this.audit = audit;
    this.clock = clock;
    this.freshness = freshness;
  }

  @Transactional
  public Object create(Actor actor, DispatchRequest request) {
    return commands.execute(
        actor.id(), "DISPATCH", request.commandId(), request, () -> execute(actor, request, null));
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public Object execute(Actor actor, DispatchRequest r, Long recommendation) {
    check(actor.role().equals("Operator"), "OPERATOR_REQUIRED", "Chỉ Operator");
    db.lockNetwork();
    check(
        !r.sourceHubId().equals(r.targetHubId())
            && r.vehicleIds().size() == r.targetSpaceIds().size(),
        "INVALID_DISPATCH",
        "Nguồn/đích hoặc số chỗ không hợp lệ");
    check(
        new HashSet<>(r.vehicleIds()).size() == r.vehicleIds().size()
            && new HashSet<>(r.targetSpaceIds()).size() == r.targetSpaceIds().size(),
        "DUPLICATE_RESOURCE",
        "Tài nguyên bị lặp");
    for (long hub : List.of(r.sourceHubId(), r.targetHubId()))
      check(
          db.row("select * from hubs where id=?", hub).get("operational_status").equals("ACTIVE"),
          "HUB_UNAVAILABLE",
          "Hub ngừng hoạt động");
    Map<String, ResourceVersionRef> refs = new TreeMap<>();
    for (var v : r.versions())
      check(
          refs.put(v.resourceType() + ":" + v.resourceId(), v) == null,
          "DUPLICATE_VERSION",
          "Version tài nguyên bị lặp");
    for (var v : refs.values()) allocation.lock(v);
    var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    var vehicles = new ArrayList<Map<String, Object>>();
    for (int i = 0; i < r.vehicleIds().size(); i++) {
      var v = db.row("select * from vehicles where id=? for update", r.vehicleIds().get(i));
      ResourceEligibilityPolicy.sharedVehicle(
          v, ResourceEligibilityPolicy.MIN_BATTERY_FOR_REDISTRIBUTION, now, freshness);
      check(
          Objects.equals(v.get("current_hub_id"), r.sourceHubId()),
          "WRONG_HUB",
          "Xe không ở Hub nguồn");
      check(
          db.count(
                  "select count(*) from incidents where vehicle_id=? and status in"
                      + " ('OPEN','ESCALATED')",
                  v.get("id"))
              == 0,
          "INCIDENT_BLOCKED",
          "Xe có sự cố");
      check(
          v.get("current_parking_space_id") != null, "POSITION_UNKNOWN", "Chưa xác định chỗ nguồn");
      var source =
          db.row(
              "select * from parking_spaces where id=? for update",
              v.get("current_parking_space_id"));
      check(
          Objects.equals(source.get("hub_id"), v.get("current_hub_id"))
              && source.get("status").equals("Occupied"),
          "POSITION_CONFLICT",
          "Vị trí xe không nhất quán");
      var target =
          db.row("select * from parking_spaces where id=? for update", r.targetSpaceIds().get(i));
      check(
          Objects.equals(target.get("hub_id"), r.targetHubId())
              && target.get("status").equals("Available")
              && target.get("active_hold_id") == null
              && db.count(
                      "select count(*) from vehicles where current_parking_space_id=?",
                      target.get("id"))
                  == 0,
          "NO_TARGET_SPACE",
          "Ô đích không trống");
      for (var pair :
          List.of(
              map("type", "VEHICLE", "id", v.get("id")),
              map("type", "PARKING_SPACE", "id", source.get("id")),
              map("type", "PARKING_SPACE", "id", target.get("id"))))
        check(
            refs.containsKey(pair.get("type") + ":" + pair.get("id")),
            "MISSING_VERSION",
            "Thiếu version xe/chỗ nguồn/chỗ đích");
      vehicles.add(v);
    }
    long order =
        db.jdbc.queryForObject(
            "insert into"
                + " dispatch_orders(code,source_hub_id,target_hub_id,operator_id,recommendation_id,vehicle_count,note)"
                + " values (?,?,?,?,?,?,?) returning id",
            Long.class,
            "DSP-" + UUID.randomUUID().toString().substring(0, 20),
            r.sourceHubId(),
            r.targetHubId(),
            actor.id(),
            recommendation,
            r.vehicleIds().size(),
            r.note());
    for (int i = 0; i < vehicles.size(); i++) {
      var v = vehicles.get(i);
      long vid = id(v, "id"),
          source = id(v, "current_parking_space_id"),
          target = r.targetSpaceIds().get(i);
      long va =
          allocation.allocate(
              refs.get("VEHICLE:" + vid),
              actor.id(),
              "UC18",
              order,
              now,
              now.plusMinutes(15),
              null);
      long sa =
          allocation.allocate(
              refs.get("PARKING_SPACE:" + source),
              actor.id(),
              "UC18",
              order,
              now,
              now.plusMinutes(15),
              null);
      long ta =
          allocation.allocate(
              refs.get("PARKING_SPACE:" + target),
              actor.id(),
              "UC18",
              order,
              now,
              now.plusMinutes(15),
              null);
      db.jdbc.update(
          "update parking_spaces set"
              + " status='Available',last_updated_at=?,resource_version=resource_version+1"
              + " where id=?",
          now,
          source);
      db.jdbc.update(
          "update vehicles set"
              + " current_hub_id=?,current_parking_space_id=?,resource_version=resource_version+1"
              + " where id=?",
          r.targetHubId(),
          target,
          vid);
      db.jdbc.update(
          "update parking_spaces set"
              + " status='Occupied',last_updated_at=?,resource_version=resource_version+1"
              + " where id=?",
          now,
          target);
      db.jdbc.update(
          "insert into"
              + " dispatch_order_items(dispatch_order_id,vehicle_id,source_space_id,target_space_id,allocation_id)"
              + " values (?,?,?,?,?)",
          order,
          vid,
          source,
          target,
          va);
      for (long aid : List.of(va, sa, ta)) allocation.finish(aid, actor.id(), "CONSUMED");
    }
    var result = get(order);
    audit.record(actor.id(), "DISPATCH", "UC18", "DISPATCH", order, r.note(), null, result);
    audit.notifyAfterCommit("DISPATCH", order);
    return result;
  }

  public Object get(long id) {
    var r = db.row("select * from dispatch_orders where id=?", id);
    return map(
        "orderId",
        id,
        "code",
        r.get("code"),
        "status",
        r.get("status"),
        "sourceHubId",
        r.get("source_hub_id"),
        "targetHubId",
        r.get("target_hub_id"),
        "vehicleCount",
        r.get("vehicle_count"),
        "createdAt",
        time(r.get("created_at")),
        "items",
        db
            .rows(
                "select vehicle_id,source_space_id,target_space_id from dispatch_order_items where"
                    + " dispatch_order_id=? order by id",
                id)
            .stream()
            .map(item ->
                Views.select(
                    item,
                    "vehicleId",
                    "vehicle_id",
                    "sourceSpaceId",
                    "source_space_id",
                    "targetSpaceId",
                    "target_space_id"))
            .toList());
  }

  @Transactional(readOnly = true)
  public Object list(int page, int size) {
    return PageResponse.of(
        db.rows("select id from dispatch_orders order by created_at desc,id desc").stream()
            .map(r -> get(id(r, "id")))
            .toList(),
        page,
        size);
  }
}
