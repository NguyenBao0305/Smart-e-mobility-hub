package com.room209.semh.service;

import static com.room209.semh.common.Db.*;

import com.room209.semh.api.dto.common.*;
import com.room209.semh.api.dto.dispatch.DispatchRequest;
import com.room209.semh.api.dto.simulation.*;
import com.room209.semh.common.*;
import com.room209.semh.domain.policy.MetricsPolicy;
import com.room209.semh.security.CurrentUser.Actor;
import com.room209.semh.simulation.SimulationContext;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SimulationService {
  private final Db db;
  private final Json json;
  private final Clock clock;
  private final MetricsPolicy metrics;
  private final MonitoringService monitoring;
  private final DispatchService dispatch;
  private final ChargingService charging;
  private final CommandService commands;
  private final AuditService audit;
  private final ResourceAllocationService allocation;
  private final PlatformTransactionManager manager;

  public SimulationService(
      Db db,
      Json json,
      Clock clock,
      MetricsPolicy metrics,
      MonitoringService monitoring,
      DispatchService dispatch,
      ChargingService charging,
      CommandService commands,
      AuditService audit,
      ResourceAllocationService allocation,
      PlatformTransactionManager manager) {
    this.db = db;
    this.json = json;
    this.clock = clock;
    this.metrics = metrics;
    this.monitoring = monitoring;
    this.dispatch = dispatch;
    this.charging = charging;
    this.commands = commands;
    this.audit = audit;
    this.allocation = allocation;
    this.manager = manager;
  }

  public Object run(Actor actor, SimulationRequest r) {
    requireOperator(actor);
    check(
        Set.of("SCEN-01", "DEMAND_SURGE", "CHARGER_FAILURE", "BATTERY_PRESSURE")
            .contains(r.scenarioCode()),
        "UNKNOWN_SCENARIO",
        "Kịch bản không được hỗ trợ");
    var parameters = r.parameters() == null ? Map.<String, Object>of() : r.parameters();
    check(
        r.duration() >= 1
            && r.duration() <= 240
            && parameters.getOrDefault("demandSurgePercent", 60) instanceof Number
            && (parameters.get("targetHubId") == null
                || parameters.get("targetHubId") instanceof Number),
        "INVALID_SCENARIO",
        "Sai duration hoặc tham số kịch bản");
    int surge = ((Number) parameters.getOrDefault("demandSurgePercent", 60)).intValue();
    check(surge >= 0 && surge <= 300, "INVALID_SCENARIO", "demandSurgePercent từ 0–300");
    Long target =
        parameters.get("targetHubId") == null
            ? null
            : ((Number) parameters.get("targetHubId")).longValue();
    var read = new TransactionTemplate(manager);
    read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    read.setReadOnly(true);
    Map<String, Object> input =
        read.execute(status -> {
          var snap = snapshot();
          if (target != null)
            check(
                ((List<?>) snap.get("hubs"))
                    .stream().anyMatch(h -> id((Map<String, Object>) h, "id") == target),
                "UNKNOWN_TARGET",
                "Không tìm thấy Hub trong snapshot");
          return map("snapshot", snap, "config", db.row("select * from system_configs where id=1"));
        });
    return execute(
        actor,
        new SimulationRequest(r.scenarioCode(), parameters, r.duration(), r.randomSeed()),
        (Map<String, Object>) input.get("snapshot"),
        (Map<String, Object>) input.get("config"));
  }

  public Object replay(Actor actor, long original) {
    requireOperator(actor);
    var run = db.row("select * from simulation_runs where id=?", original);
    check(
        run.get("initial_snapshot_json") != null && run.get("config_snapshot_json") != null,
        "LEGACY_SNAPSHOT_MISSING",
        "Lượt chạy cũ chưa lưu đủ snapshot");
    var params = json.object(run.get("parameters_json"));
    return execute(
        actor,
        new SimulationRequest(
            run.get("scenario_code").toString(),
            (Map<String, Object>) params.get("parameters"),
            ((Number) params.get("duration")).intValue(),
            id(run, "random_seed")),
        json.object(run.get("initial_snapshot_json")),
        json.object(run.get("config_snapshot_json")));
  }

  private Object execute(
      Actor actor, SimulationRequest r, Map<String, Object> snapshot, Map<String, Object> config) {
    Long target =
        r.parameters().get("targetHubId") == null
            ? null
            : ((Number) r.parameters().get("targetHubId")).longValue();
    int surge = ((Number) r.parameters().getOrDefault("demandSurgePercent", 60)).intValue();
    var tx = new TransactionTemplate(manager);
    long runId =
        tx.execute(status ->
            db.jdbc.queryForObject(
                "insert into"
                    + " simulation_runs(run_code,scenario_code,scenario_name,operator_id,random_seed,base_config_version,parameters_json,initial_snapshot_json,config_snapshot_json,started_at)"
                    + " values (?,?,?,?,?,?,?::jsonb,?::jsonb,?::jsonb,?) returning id",
                Long.class,
                "RUN-" + UUID.randomUUID().toString().substring(0, 20),
                r.scenarioCode(),
                r.scenarioCode(),
                actor.id(),
                r.randomSeed(),
                config.get("config_version"),
                json.write(
                    map(
                        "duration",
                        r.duration(),
                        "parameters",
                        r.parameters(),
                        "algorithmVersion",
                        "be02-v1")),
                json.write(snapshot),
                json.write(config),
                OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS)));
    try {
      var context = new SimulationContext(snapshot, config, r.randomSeed(), json);
      context.run(r.scenarioCode(), r.duration(), surge, target, metrics);
      var recommendations = recommendations(snapshot, context, target);
      tx.executeWithoutResult(status -> {
        for (var rec : recommendations)
          db.jdbc.update(
              "insert into"
                  + " simulation_recommendations(code,run_id,recommendation_type,priority_level,title,action_payload)"
                  + " values (?,?,?,'HIGH',?,?::jsonb)",
              "KN-" + UUID.randomUUID().toString().substring(0, 20),
              runId,
              rec.get("type"),
              rec.get("title"),
              json.write(rec.get("payload")));
        db.jdbc.update(
            "update simulation_runs set"
                + " status='COMPLETED',timeline_snapshots_json=?::jsonb,completed_at=? where id=?",
            json.write(
                map("timeline", context.history, "alerts", context.alerts, "source", "WHAT_IF")),
            OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
            runId);
      });
    } catch (Exception e) {
      tx.executeWithoutResult(status ->
          db.jdbc.update(
              "update simulation_runs set status='FAILED',failure_reason=?,completed_at=? where"
                  + " id=?",
              "Mô phỏng không hoàn tất; dữ liệu đầu vào không hợp lệ",
              OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
              runId));
    }
    return results(actor, runId);
  }

  private Map<String, Object> snapshot() {
    var overview = monitoring.overview(null);
    var hubs = new ArrayList<Object>();
    for (var h : overview.hubs())
      hubs.add(
          map(
              "id",
              h.hubId(),
              "code",
              h.code(),
              "parkingQuality",
              h.parking().quality(),
              "chargingQuality",
              h.charging().quality(),
              "maxPowerKw",
              h.maxPowerKw()));
    return map(
        "snapshotAt",
        OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
        "hubs",
        hubs,
        "vehicles",
        db
            .rows(
                "select v.*,t.battery_capacity_kwh,t.supported_connector,t.max_charging_power_kw"
                    + " from vehicles v join vehicle_types t on t.id=v.vehicle_type_id order by"
                    + " v.id")
            .stream()
            .map(v -> {
              var x = Views.vehicle(v);
              x.put("activeHoldId", v.get("active_hold_id"));
              x.put("batteryCapacityKwh", v.get("battery_capacity_kwh"));
              x.put("connectorType", v.get("supported_connector"));
              x.put("maxChargingPowerKw", v.get("max_charging_power_kw"));
              return x;
            })
            .toList(),
        "points",
        db.rows("select * from charging_points order by id").stream().map(Views::point).toList(),
        "parking",
        db
            .rows(
                "select p.*,v.id as occupying_vehicle_id from parking_spaces p left join vehicles v"
                    + " on v.current_parking_space_id=p.id order by p.id")
            .stream()
            .map(p ->
                Views.select(
                    p,
                    "id",
                    "id",
                    "hubId",
                    "hub_id",
                    "status",
                    "status",
                    "readiness",
                    "readiness",
                    "vehicleId",
                    "occupying_vehicle_id",
                    "resourceVersion",
                    "resource_version",
                    "allocationVersion",
                    "allocation_version"))
            .toList(),
        "sessions",
        db.rows("select * from charging_sessions order by id").stream()
            .map(s -> {
              var v = Views.session(s);
              v.put("queuedAt", s.get("queued_at"));
              v.put("urgencyFactor", s.get("urgency_factor"));
              return v;
            })
            .toList(),
        "allocations",
        db.rows(
            "select resource_type,resource_id,reference_id,source_use_case,start_time,end_time from"
                + " resource_allocations where status='ACTIVE' order by id"));
  }

  @SuppressWarnings("unchecked")
  private List<Map<String, Object>> recommendations(
      Map<String, Object> snapshot, SimulationContext context, Long selectedTarget) {
    class Forecast {
      final long hubId;
      final String code;
      int minAvail = Integer.MAX_VALUE;
      int minAvailMinute = Integer.MAX_VALUE;
      java.math.BigDecimal peakParking;
      int peakParkingMinute = Integer.MAX_VALUE;
      java.math.BigDecimal peakCharging;
      int peakChargingMinute = Integer.MAX_VALUE;

      Forecast(Map<String, Object> hub) {
        hubId = id(hub, "id");
        code = Objects.toString(hub.get("code"), Long.toString(hubId));
      }
    }

    var original = new SimulationContext(snapshot, context.config, 1, json);
    var result = new ArrayList<Map<String, Object>>();
    var forecasts = new LinkedHashMap<Long, Forecast>();
    for (var hub : original.rows("hubs")) {
      var forecast = new Forecast(hub);
      forecasts.put(forecast.hubId, forecast);
    }

    var threshold = recommendationNumber(context.config.get("capacity_threshold_percent"));
    if (threshold == null) threshold = new java.math.BigDecimal(50);

    for (var entry : context.history) {
      if (!(entry instanceof Map<?, ?> minuteSnapshot)
          || !(minuteSnapshot.get("hubs") instanceof List<?> hubs)) continue;

      var minuteValue = recommendationNumber(minuteSnapshot.get("virtualMinute"));
      if (minuteValue == null) continue;

      final int minute;
      try {
        minute = minuteValue.intValueExact();
      } catch (ArithmeticException ignored) {
        continue;
      }
      if (minute < 0) continue;

      for (var item : hubs) {
        if (!(item instanceof Map<?, ?> hub)) continue;
        var hubId = recommendationNumber(hub.get("hubId"));
        if (hubId == null) continue;

        final Forecast forecast;
        try {
          forecast = forecasts.get(hubId.longValueExact());
        } catch (ArithmeticException ignored) {
          continue;
        }
        if (forecast == null) continue;

        var available = recommendationNumber(hub.get("availableVehicles"));
        if (available != null) {
          try {
            int count = available.intValueExact();
            if (count >= 0
                && (count < forecast.minAvail
                    || count == forecast.minAvail && minute < forecast.minAvailMinute)) {
              forecast.minAvail = count;
              forecast.minAvailMinute = minute;
            }
          } catch (ArithmeticException ignored) {
          }
        }

        var parking = recommendationPercent(hub.get("parking"));
        if (parking != null
            && (forecast.peakParking == null
                || parking.compareTo(forecast.peakParking) > 0
                || parking.compareTo(forecast.peakParking) == 0
                    && minute < forecast.peakParkingMinute)) {
          forecast.peakParking = parking;
          forecast.peakParkingMinute = minute;
        }

        var charging = recommendationPercent(hub.get("charging"));
        if (charging != null
            && (forecast.peakCharging == null
                || charging.compareTo(forecast.peakCharging) > 0
                || charging.compareTo(forecast.peakCharging) == 0
                    && minute < forecast.peakChargingMinute)) {
          forecast.peakCharging = charging;
          forecast.peakChargingMinute = minute;
        }
      }
    }

    var usedHubs = new HashSet<Long>();
    var usedSpaces = new HashSet<Long>();

    Forecast shortage = null;
    for (var forecast : forecasts.values()) {
      if (forecast.minAvail > 1) continue;
      if (Objects.equals(selectedTarget, forecast.hubId)) {
        shortage = forecast;
        break;
      }
      if (shortage == null || forecast.minAvail < shortage.minAvail) shortage = forecast;
    }

    if (shortage != null) {
      Forecast source = null;
      List<Map<String, Object>> choices = List.of();
      for (var forecast : forecasts.values()) {
        if (forecast.hubId == shortage.hubId) continue;
        var eligible = recommendationVehicles(original, forecast.hubId);
        if (source == null || eligible.size() > choices.size()) {
          source = forecast;
          choices = eligible;
        }
      }

      var free = recommendationSpaces(original, shortage.hubId, usedSpaces);
      int maxTransfer = choices.size() > 1 ? choices.size() - 1 : choices.size();
      int n = Math.min(3, Math.min(maxTransfer, free.size()));
      if (source != null && n > 0) {
        result.add(
            redistributionRecommendation(
                original,
                source.hubId,
                shortage.hubId,
                choices,
                free,
                n,
                "Bổ sung " + n + " xe từ " + source.code + " → " + shortage.code
                    + " (" + shortage.code + " dự báo cạn còn " + shortage.minAvail
                    + " xe lúc +" + shortage.minAvailMinute + "p)"));
        usedHubs.add(source.hubId);
        usedHubs.add(shortage.hubId);
        for (int i = 0; i < n; i++) usedSpaces.add(id(free.get(i), "id"));
      }
    }

    Forecast overloaded = null;
    for (var forecast : forecasts.values()) {
      if (usedHubs.contains(forecast.hubId)
          || forecast.peakParking == null
          || forecast.peakParking.compareTo(threshold) < 0) continue;
      if (Objects.equals(selectedTarget, forecast.hubId)) {
        overloaded = forecast;
        break;
      }
      if (overloaded == null
          || forecast.peakParking.compareTo(overloaded.peakParking) > 0) {
        overloaded = forecast;
      }
    }

    if (overloaded != null) {
      Forecast destination = null;
      List<Map<String, Object>> free = List.of();
      for (var forecast : forecasts.values()) {
        if (forecast.hubId == overloaded.hubId) continue;
        var spaces = recommendationSpaces(original, forecast.hubId, usedSpaces);
        if (destination == null || spaces.size() > free.size()) {
          destination = forecast;
          free = spaces;
        }
      }

      var choices = recommendationVehicles(original, overloaded.hubId);
      int maxRelief = choices.size() > 1 ? choices.size() - 1 : choices.size();
      int n = Math.min(3, Math.min(maxRelief, free.size()));
      if (destination != null && n > 0) {
        result.add(
            redistributionRecommendation(
                original,
                overloaded.hubId,
                destination.hubId,
                choices,
                free,
                n,
                "Giải tỏa " + n + " xe từ " + overloaded.code + " → " + destination.code
                    + " (ô đỗ " + overloaded.code + " dự báo đạt "
                    + overloaded.peakParking.stripTrailingZeros().toPlainString()
                    + "% lúc +" + overloaded.peakParkingMinute + "p)"));
      }
    }

    var queue = new ArrayList<Map<String, Object>>();
    for (var session : original.rows("sessions")) {
      if ("Queued".equals(session.get("status"))) queue.add(session);
    }

    final var chargingThreshold = threshold;
    queue.sort(
        Comparator.comparingInt(
            (Map<String, Object> session) -> {
              long hubId = id(session, "hubId");
              if (Objects.equals(selectedTarget, hubId)) return 0;
              var forecast = forecasts.get(hubId);
              return forecast != null
                      && forecast.peakCharging != null
                      && forecast.peakCharging.compareTo(chargingThreshold) >= 0
                  ? 1
                  : 2;
            }));

    for (var session : queue) {
      long hubId = id(session, "hubId");
      var forecast = forecasts.get(hubId);
      if (forecast == null || !(session.get("vehicleId") instanceof Number vehicleId)) continue;

      var vehicle =
          original.rows("vehicles").stream()
              .filter(v -> id(v, "id") == vehicleId.longValue())
              .findFirst()
              .orElse(null);
      if (vehicle == null || vehicle.get("batteryLevel") == null) continue;

      var point =
          original.at("points", hubId).stream()
              .filter(p ->
                  "Available".equals(p.get("status"))
                      && "VERIFIED".equals(p.get("readiness")))
              .findFirst()
              .orElse(null);
      if (point == null) continue;

      boolean congested =
          forecast.peakCharging != null
              && forecast.peakCharging.compareTo(threshold) >= 0;
      String code = Objects.toString(session.get("code"), session.get("sessionId").toString());
      String title =
          congested
              ? "Ưu tiên lập lịch sạc " + code + " tại " + forecast.code
                  + " (cổng sạc dự báo đạt "
                  + forecast.peakCharging.stripTrailingZeros().toPlainString()
                  + "% lúc +" + forecast.peakChargingMinute + "p)"
              : "Lập lịch phiên sạc " + code + " tại " + forecast.code
                  + " (giải tỏa hàng đợi đang chờ)";

      result.add(
          map(
              "type",
              "SMART_CHARGING",
              "title",
              title,
              "payload",
              map(
                  "sessionId",
                  session.get("sessionId"),
                  "pointId",
                  point.get("id"),
                  "expectedSessionVersion",
                  session.get("version"),
                  "startTime",
                  original.start.plusMinutes(1),
                  "endTime",
                  original.start.plusMinutes(31),
                  "versions",
                  List.of(ref("VEHICLE", vehicle), ref("CHARGING_POINT", point)))));
      break;
    }

    return result;
  }

  private java.math.BigDecimal recommendationPercent(Object occupancy) {
    if (occupancy instanceof MetricsPolicy.OccupancyResult result) return result.percent();
    if (occupancy instanceof Map<?, ?> values) {
      return recommendationNumber(values.get("percent"));
    }
    return null;
  }

  private java.math.BigDecimal recommendationNumber(Object value) {
    if (value instanceof java.math.BigDecimal decimal) return decimal;
    if (!(value instanceof Number) && !(value instanceof CharSequence)) return null;
    try {
      return new java.math.BigDecimal(value.toString());
    } catch (NumberFormatException ignored) {
      return null;
    }
  }

  private List<Map<String, Object>> recommendationVehicles(
      SimulationContext original, long hubId) {
    return original.at("vehicles", hubId).stream()
        .filter(v -> {
          var battery = recommendationNumber(v.get("batteryLevel"));
          return "Available".equals(v.get("status"))
              && "VERIFIED".equals(v.get("readiness"))
              && "SHARED".equals(v.get("ownershipType"))
              && battery != null
              && battery.compareTo(java.math.BigDecimal.valueOf(30)) >= 0
              && !Boolean.TRUE.equals(v.get("cableConnected"))
              && v.get("parkingSpaceId") != null
              && v.get("activeHoldId") == null;
        })
        .toList();
  }

  private List<Map<String, Object>> recommendationSpaces(
      SimulationContext original, long hubId, Set<Long> usedSpaces) {
    return original.at("parking", hubId).stream()
        .filter(p ->
            "Available".equals(p.get("status"))
                && "VERIFIED".equals(p.get("readiness"))
                && !usedSpaces.contains(id(p, "id")))
        .toList();
  }

  private Map<String, Object> redistributionRecommendation(
      SimulationContext original,
      long source,
      long target,
      List<Map<String, Object>> choices,
      List<Map<String, Object>> free,
      int count,
      String title) {
    var vehicles = new ArrayList<Long>();
    var spaces = new ArrayList<Long>();
    var versions = new ArrayList<ResourceVersionRef>();

    for (int i = 0; i < count; i++) {
      var vehicle = choices.get(i);
      var destination = free.get(i);
      long parkingId = ((Number) vehicle.get("parkingSpaceId")).longValue();
      var departure =
          original.rows("parking").stream()
              .filter(p -> id(p, "id") == parkingId)
              .findFirst()
              .orElseThrow();

      vehicles.add(id(vehicle, "id"));
      spaces.add(id(destination, "id"));
      versions.add(ref("VEHICLE", vehicle));
      versions.add(ref("PARKING_SPACE", departure));
      versions.add(ref("PARKING_SPACE", destination));
    }

    return map(
        "type",
        "REDISTRIBUTION",
        "title",
        title,
        "payload",
        new DispatchRequest(
            "simulation", source, target, vehicles, spaces, versions, "What-if recommendation"));
  }

  private ResourceVersionRef ref(String type, Map<String, Object> row) {
    return new ResourceVersionRef(
        type, id(row, "id"), id(row, "resourceVersion"), id(row, "allocationVersion"));
  }

  @Transactional(readOnly = true)
  public Object results(Actor actor, long run) {
    check(actor.role().equals("Operator"), "OPERATOR_REQUIRED", "Chỉ Operator");
    var r = db.row("select * from simulation_runs where id=?", run);
    var recs = new ArrayList<Object>();
    for (var rec :
        db.rows("select * from simulation_recommendations where run_id=? order by id", run))
      recs.add(
          map(
              "id",
              rec.get("id"),
              "code",
              rec.get("code"),
              "type",
              rec.get("recommendation_type"),
              "title",
              rec.get("title"),
              "status",
              rec.get("status"),
              "version",
              rec.get("version"),
              "actionPayload",
              json.read(rec.get("action_payload").toString()),
              "appliedResult",
              rec.get("applied_result_json") == null
                  ? null
                  : json.read(rec.get("applied_result_json").toString())));
    return map(
        "runId",
        run,
        "scenarioCode",
        r.get("scenario_code"),
        "status",
        r.get("status"),
        "seed",
        r.get("random_seed"),
        "baseConfigVersion",
        r.get("base_config_version"),
        "source",
        "WHAT_IF",
        "parameters",
        json.read(r.get("parameters_json").toString()),
        "initialSnapshot",
        r.get("initial_snapshot_json") == null
            ? null
            : json.read(r.get("initial_snapshot_json").toString()),
        "configSnapshot",
        r.get("config_snapshot_json") == null
            ? null
            : json.read(r.get("config_snapshot_json").toString()),
        "result",
        r.get("timeline_snapshots_json") == null
            ? null
            : json.read(r.get("timeline_snapshots_json").toString()),
        "failureReason",
        r.get("failure_reason"),
        "recommendations",
        recs);
  }

  @Transactional
  public Object apply(Actor actor, long recommendation, ApplyRecommendationRequest request) {
    check(actor.role().equals("Operator"), "OPERATOR_REQUIRED", "Chỉ Operator");
    return commands.execute(
        actor.id(),
        "APPLY_RECOMMENDATION",
        request.commandId(),
        map("recommendationId", recommendation, "request", request),
        () -> {
          db.lockNetwork();
          var rec =
              db.row(
                  "select * from simulation_recommendations where id=? for update", recommendation);
          var run = db.row("select * from simulation_runs where id=?", rec.get("run_id"));
          check(
              run.get("status").equals("COMPLETED"), "RUN_NOT_COMPLETED", "Mô phỏng chưa hoàn tất");
          if (rec.get("status").equals("APPLIED"))
            return json.read(rec.get("applied_result_json").toString());
          check(
              rec.get("status").equals("PENDING"),
              "STALE_RECOMMENDATION",
              "Khuyến nghị không còn hiệu lực");
          version(rec, "version", request.expectedRecommendationVersion());
          var config = db.row("select * from system_configs where id=1 for share");
          check(
              id(config, "config_version") == request.expectedConfigVersion()
                  && id(run, "base_config_version") == request.expectedConfigVersion(),
              "CONFIG_CONFLICT",
              "Cấu hình đã thay đổi");
          var payload = json.object(rec.get("action_payload"));
          var baseline = json.canonical(payload.get("versions"));
          check(
              baseline.equals(json.canonical(request.versions())),
              "VERSION_PAYLOAD_MISMATCH",
              "Versions phải khớp snapshot khuyến nghị");
          for (var ref : request.versions()) allocation.lock(ref);
          Object result;
          if (rec.get("recommendation_type").equals("REDISTRIBUTION")) {
            var plan = json.read(rec.get("action_payload").toString(), DispatchRequest.class);
            result = dispatch.execute(actor, plan, recommendation);
          } else result = charging.applyPlan(actor, payload);
          db.jdbc.update(
              "update simulation_recommendations set"
                  + " status='APPLIED',applied_by_operator_id=?,applied_at=?,applied_result_json=?::jsonb,version=version+1"
                  + " where id=?",
              actor.id(),
              OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
              json.write(result),
              recommendation);
          audit.record(
              actor.id(),
              "APPLY_RECOMMENDATION",
              "UC23",
              "RECOMMENDATION",
              recommendation,
              null,
              null,
              result);
          audit.notifyAfterCommit("RECOMMENDATION_APPLIED", recommendation);
          return result;
        });
  }

  private void requireOperator(Actor actor) {
    check(
        actor.role().equals("Operator")
            && db.count(
                    "select count(*) from users where id=? and role='Operator' and status='Active'",
                    actor.id())
                == 1,
        "OPERATOR_REQUIRED",
        "Chỉ Operator hoạt động được chạy mô phỏng");
  }
}
