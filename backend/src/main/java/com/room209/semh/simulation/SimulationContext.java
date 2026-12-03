package com.room209.semh.simulation;

import static com.room209.semh.common.Db.*;

import com.room209.semh.common.*;
import com.room209.semh.domain.policy.MetricsPolicy;
import java.time.*;
import java.util.*;

/** Detached values only: no entity manager, repository or operational notification sink. */
public class SimulationContext {
  public final Map<String, Object> state;
  public final Map<String, Object> config;
  public final Random random;
  public final OffsetDateTime start;
  private final Map<String, Map<String, Object>> alertStore = new LinkedHashMap<>();
  public final List<Object> history = new ArrayList<>();
  public final List<Object> alerts = new ArrayList<>();

  public SimulationContext(
      Map<String, Object> snapshot, Map<String, Object> config, long seed, Json json) {
    this.state = json.object(json.write(snapshot));
    this.config = json.object(json.write(config));
    this.random = new Random(seed);
    this.start = OffsetDateTime.parse(state.get("snapshotAt").toString());
  }

  @SuppressWarnings("unchecked")
  public List<Map<String, Object>> rows(String key) {
    return (List<Map<String, Object>>) state.get(key);
  }

  private boolean same(Object a, Object b) {
    return a != null && b != null && a.toString().equals(b.toString());
  }

  public List<Map<String, Object>> at(String key, long hub) {
    return rows(key).stream().filter(r -> same(r.get("hubId"), hub)).toList();
  }

  public void run(String scenario, int minutes, int surge, Long target, MetricsPolicy metrics) {
    var returns = new TreeMap<Integer, List<Map<String, Object>>>();
    var unplug = new TreeMap<Integer, List<Map<String, Object>>>();
    if (scenario.equals("CHARGER_FAILURE")
        && rows("points").stream().noneMatch(p -> target == null || same(p.get("hubId"), target)))
      throw new IllegalArgumentException("Scenario has no charging point");
    if (scenario.equals("BATTERY_PRESSURE"))
      for (var v : rows("vehicles"))
        if (v.get("status").equals("Available")
            && v.get("ownershipType").equals("SHARED")
            && (target == null || same(v.get("hubId"), target))) {
          v.put("batteryLevel", 10);
          v.put("status", "WaitingForCharge");
          boolean exists =
              rows("sessions").stream()
                  .anyMatch(s ->
                      same(s.get("vehicleId"), v.get("id"))
                          && Set.of("Queued", "Scheduled", "Active", "Paused")
                              .contains(s.get("status")));
          if (!exists)
            rows("sessions")
                .add(
                    map(
                        "sessionId",
                        -id(v, "id"),
                        "hubId",
                        v.get("hubId"),
                        "vehicleId",
                        v.get("id"),
                        "status",
                        "Queued",
                        "urgencyFactor",
                        0,
                        "queuedAt",
                        start.toString()));
        }
    for (int minute = 0; minute <= minutes; minute++) {
      var now = start.plusMinutes(minute);
      for (var p : unplug.getOrDefault(minute, List.of())) {
        if (p.get("status").equals("Occupied")) {
          p.put("status", "Available");
          p.put("cableConnected", false);
          for (var v : rows("vehicles"))
            if (same(v.get("id"), p.get("connectedVehicleId"))) {
              v.put("cableConnected", false);
              v.put("status", "Available");
            }
          p.put("connectedVehicleId", null);
        }
      }
      charge(minute, now, unplug);
      if (scenario.equals("CHARGER_FAILURE") && minute == minutes / 3) {
        for (var p : rows("points"))
          if (target == null || same(p.get("hubId"), target)) {
            p.put("status", "OutOfService");
            p.put("currentPowerKw", 0);
            for (var session : rows("sessions"))
              if (same(session.get("chargingPointId"), p.get("id"))
                  && Set.of("Active", "Paused").contains(session.get("status")))
                session.put("status", "InterruptedByFault");
            break;
          }
      }
      for (var vehicle : returns.getOrDefault(minute, List.of())) {
        var spaces =
            rows("parking").stream()
                .filter(p -> p.get("status").equals("Available"))
                .toList();
        if (!spaces.isEmpty()) {
          var p = spaces.get(random.nextInt(spaces.size()));
          p.put("status", "Occupied");
          p.put("vehicleId", vehicle.get("id"));
          vehicle.put("hubId", p.get("hubId"));
          vehicle.put("parkingSpaceId", p.get("id"));
          vehicle.put("status", "Available");
        }
      }
      if (random.nextDouble() < Math.min(.95, .20 * (1 + surge / 100.0))) {
        var candidates =
            rows("vehicles").stream()
                .filter(v ->
                    v.get("status").equals("Available")
                        && v.get("ownershipType").equals("SHARED")
                        && v.get("batteryLevel") instanceof Number n
                        && n.intValue() >= 25
                        && !Boolean.TRUE.equals(v.get("cableConnected"))
                        && (target == null || same(v.get("hubId"), target)))
                .toList();
        if (!candidates.isEmpty()) {
          var v = candidates.get(random.nextInt(candidates.size()));
          for (var p : rows("parking"))
            if (same(p.get("vehicleId"), v.get("id"))) {
              p.put("status", "Available");
              p.put("vehicleId", null);
            }
          v.put("status", "InUse");
          v.put("hubId", null);
          v.put("parkingSpaceId", null);
          returns.computeIfAbsent(minute + 10 + random.nextInt(21), k -> new ArrayList<>()).add(v);
        }
      }
      var sample = new ArrayList<Object>();
      for (var h : rows("hubs")) {
        long hub = id(h, "id");
        var parking =
            at("parking", hub).stream()
                .filter(p ->
                    p.get("readiness").equals("VERIFIED")
                        && !p.get("status").equals("OutOfService"))
                .toList();
        var points =
            at("points", hub).stream()
                .filter(p ->
                    p.get("readiness").equals("VERIFIED")
                        && !p.get("status").equals("OutOfService"))
                .toList();
        var pq = MetricsPolicy.DataQuality.VALID;
        var cq = MetricsPolicy.DataQuality.VALID;
        var pm =
            metrics.calculateOccupancy(
                new MetricsPolicy.OccupancyInput(
                    parking.stream().filter(p -> p.get("status").equals("Occupied")).count(),
                    (long) parking.size(),
                    pq));
        var cm =
            metrics.calculateOccupancy(
                new MetricsPolicy.OccupancyInput(
                    points.stream()
                        .filter(p -> Set.of("Reserved", "Occupied").contains(p.get("status")))
                        .count(),
                    (long) points.size(),
                    cq));
        var m =
            map(
                "hubId",
                hub,
                "parking",
                pm,
                "charging",
                cm,
                "availableVehicles",
                at("vehicles", hub).stream()
                    .filter(v -> v.get("status").equals("Available"))
                    .count());
        sample.add(m);
        var threshold = decimal(config, "capacity_threshold_percent");
        alert(hub, "PARKING", pm.percent(), threshold, minute);
        alert(hub, "CHARGING", cm.percent(), threshold, minute);
      }
      history.add(
          map("virtualMinute", minute, "virtualTime", now, "source", "WHAT_IF", "hubs", sample));
    }
  }

  private void alert(
      long hub,
      String category,
      java.math.BigDecimal percent,
      java.math.BigDecimal threshold,
      int minute) {
    if (percent == null) return;
    String key = hub + ":" + category;
    if (percent.compareTo(threshold) >= 0) {
      if (!alertStore.containsKey(key)) {
        var event =
            map(
                "virtualMinute",
                minute,
                "hubId",
                hub,
                "category",
                category,
                "status",
                "OPEN",
                "source",
                "WHAT_IF");
        alertStore.put(key, event);
        alerts.add(event);
      }
    } else if (alertStore.remove(key) != null)
      alerts.add(
          map(
              "virtualMinute",
              minute,
              "hubId",
              hub,
              "category",
              category,
              "status",
              "RESOLVED",
              "source",
              "WHAT_IF"));
  }

  private Map<String, Object> find(String key, String field, Object value) {
    return rows(key).stream().filter(r -> same(r.get(field), value)).findFirst().orElseThrow();
  }

  private void charge(
      int minute, OffsetDateTime now, Map<Integer, List<Map<String, Object>>> unplug) {
    for (var s : rows("sessions"))
      if (s.get("status").equals("Active")) {
        var p = find("points", "id", s.get("chargingPointId"));
        var v = find("vehicles", "id", s.get("vehicleId"));
        if (p.get("status").equals("OutOfService")) {
          s.put("status", "InterruptedByFault");
          v.put("status", "WaitingForCharge");
          continue;
        }
        double kw = ((Number) p.get("currentPowerKw")).doubleValue(),
            capacity = ((Number) v.get("batteryCapacityKwh")).doubleValue();
        double battery = ((Number) v.get("batteryLevel")).doubleValue() + kw / capacity / 60 * 100;
        v.put("batteryLevel", Math.min(100, battery));
        if (battery >= 100
            || s.get("scheduledEndTime") != null
                && !OffsetDateTime.parse(s.get("scheduledEndTime").toString()).isAfter(now)) {
          s.put("status", "Completed");
          p.put("currentPowerKw", 0);
          v.put("status", "WaitingForCharge");
          unplug.computeIfAbsent(minute + 1, k -> new ArrayList<>()).add(p);
        }
      }
    var queue = new ArrayList<Map<String, Object>>();
    for (var s : rows("sessions")) if (s.get("status").equals("Queued")) queue.add(s);
    var priorities =
        new HashMap<Long, com.room209.semh.domain.policy.ChargingPriorityPolicy.Priority>();
    for (var s : queue) {
      var v = find("vehicles", "id", s.get("vehicleId"));
      Integer battery =
          v.get("batteryLevel") == null ? null : ((Number) v.get("batteryLevel")).intValue();
      boolean override =
          s.get("overrideExpiresAt") != null
              && OffsetDateTime.parse(s.get("overrideExpiresAt").toString()).isAfter(now);
      priorities.put(
          id(s, "sessionId"),
          com.room209.semh.domain.policy.ChargingPriorityPolicy.calculate(
              battery,
              override && Boolean.TRUE.equals(s.get("emergencyOverride")),
              override ? (Integer) s.get("manualOverrideRank") : null,
              OffsetDateTime.parse(s.get("queuedAt").toString()),
              now,
              id(s, "sessionId"),
              new java.math.BigDecimal(s.get("urgencyFactor").toString()),
              decimal(config, "battery_weight"),
              decimal(config, "urgency_weight"),
              decimal(config, "waiting_weight")));
    }
    queue.sort((a, b) ->
        com.room209.semh.domain.policy.ChargingPriorityPolicy.ORDER.compare(
            priorities.get(id(a, "sessionId")), priorities.get(id(b, "sessionId"))));
    for (var s : queue) {
      var v = find("vehicles", "id", s.get("vehicleId"));
      if (v.get("batteryLevel") == null
          || Boolean.TRUE.equals(v.get("cableConnected"))
          || v.get("activeHoldId") != null
          || !Set.of("Available", "WaitingForCharge").contains(v.get("status"))) continue;
      for (var p : at("points", ((Number) s.get("hubId")).longValue())) {
        if (!p.get("status").equals("Available")
            || !p.get("readiness").equals("VERIFIED")) continue;
        boolean conflict =
            rows("allocations").stream()
                .anyMatch(a ->
                    a.get("resource_type").equals("CHARGING_POINT")
                        && same(a.get("resource_id"), p.get("id"))
                        && OffsetDateTime.parse(a.get("start_time").toString())
                            .isBefore(now.plusMinutes(30))
                        && OffsetDateTime.parse(a.get("end_time").toString()).isAfter(now));
        if (conflict) continue;
        s.put("status", "Active");
        s.put("chargingPointId", p.get("id"));
        s.put("scheduledStartTime", now.toString());
        s.put("scheduledEndTime", now.plusMinutes(30).toString());
        p.put("status", "Occupied");
        p.put("cableConnected", true);
        p.put("connectedVehicleId", v.get("id"));
        p.put("currentPowerKw", 0.0);
        v.put("status", "Charging");
        v.put("cableConnected", true);
        break;
      }
    }
  }
}
