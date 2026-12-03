package com.room209.semh.service;

import static com.room209.semh.common.Db.id;
import static com.room209.semh.common.Db.map;
import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.api.dto.common.ResourceVersionRef;
import com.room209.semh.api.dto.simulation.ApplyRecommendationRequest;
import com.room209.semh.api.dto.simulation.SimulationRequest;
import com.room209.semh.common.exception.BusinessException;
import com.room209.semh.integration.PostgresIntegrationTestSupport;
import com.room209.semh.security.CurrentUser.Actor;
import java.net.http.HttpClient;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class SimulationServiceTest extends PostgresIntegrationTestSupport {

  @Autowired private SimulationService simulation;

  private static final Actor OPERATOR = new Actor(2L, "Operator", "Trần Minh");
  private static final Actor STUDENT = new Actor(3L, "Student", "Nguyễn An");

  private String captureOperationalTables() {
    return json.canonical(
        map(
            "vehicles", db.rows("select * from vehicles order by id"),
            "parking_spaces", db.rows("select * from parking_spaces order by id"),
            "charging_points", db.rows("select * from charging_points order by id"),
            "operational_alerts", db.rows("select * from operational_alerts order by id"),
            "trips", db.rows("select * from trips order by id"),
            "charging_sessions", db.rows("select * from charging_sessions order by id"),
            "dispatch_orders", db.rows("select * from dispatch_orders order by id"),
            "resource_allocations", db.rows("select * from resource_allocations order by id"),
            "audit_logs", db.rows("select * from audit_logs order by id")));
  }

  @SuppressWarnings("unchecked")
  private ApplyRecommendationRequest buildApplyRequest(String commandId, Map<String, Object> rec) {
    var payload = (Map<String, Object>) rec.get("actionPayload");
    List<ResourceVersionRef> versions =
        List.of(json.read(json.write(payload.get("versions")), ResourceVersionRef[].class));
    return new ApplyRecommendationRequest(
        commandId,
        ((Number) rec.get("version")).longValue(),
        1L,
        versions);
  }

  @Test
  @SuppressWarnings("unchecked")
  void allFourScenariosExecuteInRamWithZeroOperationalMutationsAndUc22Retrieval()
      throws Exception {
    String beforeOps = captureOperationalTables();
    HttpClient op = client();
    login(op, "operator.demo@school.example");
    var token = csrf(op);

    // [SPEC-CONFLICT] O06 UI exposes 3 scenarios while backend SimulationService accepts 4 incl. SCEN-01.
    for (String scenarioCode :
        List.of("DEMAND_SURGE", "CHARGER_FAILURE", "BATTERY_PRESSURE", "SCEN-01")) {
      long targetHubId = "DEMAND_SURGE".equals(scenarioCode) ? 4L : 1L;
      var runResp =
          http(
              op,
              "POST",
              "/api/v1/occ/simulations/runs",
              new SimulationRequest(
                  scenarioCode,
                  map("targetHubId", targetHubId, "demandSurgePercent", 60),
                  30,
                  20261128L),
              token);
      assertEquals(201, runResp.statusCode(), scenarioCode + ": " + runResp.body());
      var runBody = json.object(runResp.body());
      assertEquals("COMPLETED", runBody.get("status"));
      assertEquals("WHAT_IF", runBody.get("source"));
      assertEquals(scenarioCode, runBody.get("scenarioCode"));
      assertEquals(20261128L, ((Number) runBody.get("seed")).longValue());

      // UC22: retrieve stored results and verify consistency
      long runId = ((Number) runBody.get("runId")).longValue();
      var getResp = http(op, "GET", "/api/v1/occ/simulations/runs/" + runId + "/results");
      assertEquals(200, getResp.statusCode(), getResp.body());
      var getBody = json.object(getResp.body());
      assertEquals(json.canonical(runBody.get("result")), json.canonical(getBody.get("result")));

      var resultMap = (Map<String, Object>) getBody.get("result");
      var timeline = (List<Map<String, Object>>) resultMap.get("timeline");
      assertEquals(31, timeline.size(), "Timeline should include minute 0..30");
    }

    assertEquals(
        beforeOps,
        captureOperationalTables(),
        "Simulation runs must not mutate any operational table");
  }

  @Test
  void invalidScenarioDurationSurgeTargetAndRoleAreRejected() throws Exception {
    HttpClient op = client();
    login(op, "operator.demo@school.example");
    var opToken = csrf(op);

    // Unknown scenario -> 400
    var badScen =
        http(
            op,
            "POST",
            "/api/v1/occ/simulations/runs",
            new SimulationRequest("UNKNOWN_SCEN", map("targetHubId", 1L), 30, 1L),
            opToken);
    assertEquals(400, badScen.statusCode(), badScen.body());
    assertEquals("UNKNOWN_SCENARIO", json.object(badScen.body()).get("code"));

    // Duration out of [1..240] -> 400
    // [SPEC-CONFLICT] ch2 L2135 cites 24h (1440m) and L2145 cites 30..480m; backend enforces 1..240m.
    for (int badDuration : List.of(0, 241)) {
      var badDurResp =
          http(
              op,
              "POST",
              "/api/v1/occ/simulations/runs",
              new SimulationRequest("DEMAND_SURGE", map("targetHubId", 1L), badDuration, 1L),
              opToken);
      assertEquals(400, badDurResp.statusCode(), badDurResp.body());
    }

    // Invalid demandSurgePercent (-1, 301, non-number) -> 400
    for (Object badSurge : List.of(-1, 301, "invalid")) {
      var badSurgeResp =
          http(
              op,
              "POST",
              "/api/v1/occ/simulations/runs",
              new SimulationRequest(
                  "DEMAND_SURGE",
                  map("targetHubId", 1L, "demandSurgePercent", badSurge),
                  30,
                  1L),
              opToken);
      assertEquals(400, badSurgeResp.statusCode(), badSurgeResp.body());
      assertEquals("INVALID_SCENARIO", json.object(badSurgeResp.body()).get("code"));
    }

    // Non-numeric targetHubId -> 400 INVALID_SCENARIO
    var badTargetTypeResp =
        http(
            op,
            "POST",
            "/api/v1/occ/simulations/runs",
            new SimulationRequest("DEMAND_SURGE", map("targetHubId", "HUB-A"), 30, 1L),
            opToken);
    assertEquals(400, badTargetTypeResp.statusCode(), badTargetTypeResp.body());
    assertEquals("INVALID_SCENARIO", json.object(badTargetTypeResp.body()).get("code"));

    // Non-existent numeric targetHubId -> 404 UNKNOWN_TARGET
    var missingHubResp =
        http(
            op,
            "POST",
            "/api/v1/occ/simulations/runs",
            new SimulationRequest("DEMAND_SURGE", map("targetHubId", 999L), 30, 1L),
            opToken);
    assertEquals(404, missingHubResp.statusCode(), missingHubResp.body());
    assertEquals("UNKNOWN_TARGET", json.object(missingHubResp.body()).get("code"));

    // Student blocked by RBAC (403)
    HttpClient student = client();
    login(student, "student.demo@school.example");
    var studentResp =
        http(
            student,
            "POST",
            "/api/v1/occ/simulations/runs",
            new SimulationRequest("DEMAND_SURGE", map("targetHubId", 1L), 30, 1L),
            csrf(student));
    assertEquals(403, studentResp.statusCode());
    assertThrows(
        BusinessException.class,
        () ->
            simulation.run(
                STUDENT, new SimulationRequest("DEMAND_SURGE", map("targetHubId", 1L), 30, 1L)));
  }

  @Test
  @SuppressWarnings("unchecked")
  void replayIsDeterministicAndMaxHorizonCompletesUnder5000Ms() throws Exception {
    long startNs = System.nanoTime();
    var original =
        (Map<String, Object>)
            simulation.run(
                OPERATOR,
                new SimulationRequest(
                    "DEMAND_SURGE",
                    map("targetHubId", 4L, "demandSurgePercent", 60),
                    240,
                    20261128L));
    long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
    assertEquals("COMPLETED", original.get("status"));
    assertTrue(elapsedMs < 5000L, "NFR-01 requires simulation < 5000ms, took " + elapsedMs + "ms");

    long originalRunId = ((Number) original.get("runId")).longValue();

    // Mutate operational state and advance clock before replay
    clock.advance(600);
    db.jdbc.update("update vehicles set battery_level=15 where id=13");

    HttpClient op = client();
    login(op, "operator.demo@school.example");
    var replayResp =
        http(op, "POST", "/api/v1/occ/simulations/runs/" + originalRunId + "/replay", null, csrf(op));
    assertEquals(201, replayResp.statusCode(), replayResp.body());
    var replay = json.object(replayResp.body());

    assertEquals("COMPLETED", replay.get("status"));
    assertNotEquals(originalRunId, ((Number) replay.get("runId")).longValue());
    assertEquals(20261128L, ((Number) replay.get("seed")).longValue());
    assertEquals(
        json.canonical(original.get("initialSnapshot")),
        json.canonical(replay.get("initialSnapshot")));
    assertEquals(json.canonical(original.get("result")), json.canonical(replay.get("result")));
  }

  @Test
  @SuppressWarnings("unchecked")
  void applyRedistributionRecommendationIsIdempotentAndExecutesDispatch() throws Exception {
    var run =
        (Map<String, Object>)
            simulation.run(
                OPERATOR,
                new SimulationRequest("DEMAND_SURGE", map("targetHubId", 4L), 10, 42L));
    var rec =
        ((List<Map<String, Object>>) run.get("recommendations"))
            .stream()
                .filter(r -> "REDISTRIBUTION".equals(r.get("type")))
                .findFirst()
                .orElseThrow();
    long recId = ((Number) rec.get("id")).longValue();
    var req = buildApplyRequest("cmd-redist-1", rec);

    HttpClient op = client();
    login(op, "operator.demo@school.example");
    var token = csrf(op);

    var firstResp =
        http(op, "POST", "/api/v1/occ/simulations/recommendations/" + recId + "/apply", req, token);
    assertEquals(200, firstResp.statusCode(), firstResp.body());
    var firstBody = json.object(firstResp.body());
    assertEquals("COMPLETED", firstBody.get("status"));

    var recRow = db.row("select * from simulation_recommendations where id=?", recId);
    assertEquals("APPLIED", recRow.get("status"));
    assertEquals(1L, id(recRow, "version"));
    assertEquals(1, db.count("select count(*) from dispatch_orders where recommendation_id=?", recId));
    assertEquals(1, db.count("select count(*) from audit_logs where action_type='APPLY_RECOMMENDATION'"));

    // Idempotent replay with same commandId & payload
    var repeatResp =
        http(op, "POST", "/api/v1/occ/simulations/recommendations/" + recId + "/apply", req, token);
    assertEquals(200, repeatResp.statusCode(), repeatResp.body());
    assertEquals(json.canonical(firstBody), json.canonical(json.object(repeatResp.body())));
    assertEquals(1, db.count("select count(*) from dispatch_orders"));

    // Same commandId with altered payload -> 409 COMMAND_REUSED
    var conflictReq =
        new ApplyRecommendationRequest(
            "cmd-redist-1", 99L, req.expectedConfigVersion(), req.versions());
    var conflictResp =
        http(
            op,
            "POST",
            "/api/v1/occ/simulations/recommendations/" + recId + "/apply",
            conflictReq,
            token);
    assertEquals(409, conflictResp.statusCode(), conflictResp.body());
    assertEquals("COMMAND_REUSED", json.object(conflictResp.body()).get("code"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void applySmartChargingRecommendationSchedulesQueuedSession() throws Exception {
    // Seed a Queued AUTO_HUB_SCAN session on vehicle 8 (E-045) at Hub 1
    var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    db.jdbc.update(
        "update vehicles set battery_level=18, needs_charging=true, status='WaitingForCharge',"
            + " status_reason='LOW_BATTERY' where id=8");
    long sessionId =
        db.jdbc.queryForObject(
            "insert into charging_sessions(code, vehicle_id, hub_id, request_source, status,"
                + " battery_at_request, urgency_factor, queued_at)"
                + " values ('CS-SIM-SMART-1', 8, 1, 'AUTO_HUB_SCAN', 'Queued', 18, 0.80, ?) returning id",
            Long.class,
            now);

    var run =
        (Map<String, Object>)
            simulation.run(
                OPERATOR,
                new SimulationRequest("DEMAND_SURGE", map("targetHubId", 4L), 10, 42L));
    var smartRec =
        ((List<Map<String, Object>>) run.get("recommendations"))
            .stream()
                .filter(r -> "SMART_CHARGING".equals(r.get("type")))
                .findFirst()
                .orElseThrow();
    long recId = ((Number) smartRec.get("id")).longValue();
    var req = buildApplyRequest("cmd-smart-1", smartRec);

    HttpClient op = client();
    login(op, "operator.demo@school.example");
    var resp =
        http(
            op,
            "POST",
            "/api/v1/occ/simulations/recommendations/" + recId + "/apply",
            req,
            csrf(op));
    assertEquals(200, resp.statusCode(), resp.body());

    var updatedSession = db.row("select * from charging_sessions where id=?", sessionId);
    assertEquals("Scheduled", updatedSession.get("status"));
    assertNotNull(updatedSession.get("charging_point_id"));
    assertNotNull(updatedSession.get("allocation_id"));
    assertEquals(
        "APPLIED",
        db.row("select status from simulation_recommendations where id=?", recId).get("status"));
    assertEquals(0, db.count("select count(*) from dispatch_orders"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void failedRunStaleRecommendationVersionMismatchAndConfigDriftBlockApply() throws Exception {
    // 1. Real FAILED run when CHARGER_FAILURE targets a hub with zero charging points
    long emptyHubId =
        db.jdbc.queryForObject(
            "insert into hubs(code, name, location, parking_capacity, max_power_limit_kw,"
                + " operational_status, last_telemetry_at) values ('HUB-E', 'Empty Hub', 'Test', 5,"
                + " 50.00, 'ACTIVE', ?) returning id",
            Long.class,
            OffsetDateTime.now(clock));
    String beforeOps = captureOperationalTables();
    var failedEngineRun =
        (Map<String, Object>)
            simulation.run(
                OPERATOR,
                new SimulationRequest("CHARGER_FAILURE", map("targetHubId", emptyHubId), 10, 42L));
    assertEquals("FAILED", failedEngineRun.get("status"));
    assertNotNull(failedEngineRun.get("failureReason"));
    assertTrue(((List<?>) failedEngineRun.get("recommendations")).isEmpty());
    assertEquals(beforeOps, captureOperationalTables());

    // 2. Create a COMPLETED run with a REDISTRIBUTION recommendation and test all 409 guards
    var run =
        (Map<String, Object>)
            simulation.run(
                OPERATOR,
                new SimulationRequest("DEMAND_SURGE", map("targetHubId", 4L), 10, 42L));
    long runId = ((Number) run.get("runId")).longValue();
    var rec =
        ((List<Map<String, Object>>) run.get("recommendations"))
            .stream()
                .filter(r -> "REDISTRIBUTION".equals(r.get("type")))
                .findFirst()
                .orElseThrow();
    long recId = ((Number) rec.get("id")).longValue();

    HttpClient op = client();
    login(op, "operator.demo@school.example");
    var token = csrf(op);

    // 2a. Stale resource version -> 409 VERSION_CONFLICT
    var payload = (Map<String, Object>) rec.get("actionPayload");
    long firstVehicleId = ((List<Number>) payload.get("vehicleIds")).getFirst().longValue();
    db.jdbc.update(
        "update vehicles set resource_version=resource_version+1 where id=?", firstVehicleId);
    var staleResourceResp =
        http(
            op,
            "POST",
            "/api/v1/occ/simulations/recommendations/" + recId + "/apply",
            buildApplyRequest("cmd-stale-res", rec),
            token);
    assertEquals(409, staleResourceResp.statusCode(), staleResourceResp.body());
    assertEquals("VERSION_CONFLICT", json.object(staleResourceResp.body()).get("code"));

    // Restore vehicle version to test config drift
    db.jdbc.update(
        "update vehicles set resource_version=resource_version-1 where id=?", firstVehicleId);

    // 2b. Config version drift -> 409 CONFIG_CONFLICT
    db.jdbc.update("update system_configs set config_version=config_version+1 where id=1");
    var configDriftResp =
        http(
            op,
            "POST",
            "/api/v1/occ/simulations/recommendations/" + recId + "/apply",
            buildApplyRequest("cmd-cfg-drift", rec),
            token);
    assertEquals(409, configDriftResp.statusCode(), configDriftResp.body());
    assertEquals("CONFIG_CONFLICT", json.object(configDriftResp.body()).get("code"));
    db.jdbc.update("update system_configs set config_version=1 where id=1");

    // 2c. STALE recommendation status -> 409 STALE_RECOMMENDATION
    db.jdbc.update("update simulation_recommendations set status='STALE' where id=?", recId);
    var staleRecResp =
        http(
            op,
            "POST",
            "/api/v1/occ/simulations/recommendations/" + recId + "/apply",
            buildApplyRequest("cmd-stale-rec", rec),
            token);
    assertEquals(409, staleRecResp.statusCode(), staleRecResp.body());
    assertEquals("STALE_RECOMMENDATION", json.object(staleRecResp.body()).get("code"));
    db.jdbc.update("update simulation_recommendations set status='PENDING' where id=?", recId);

    // 2d. FAILED run blocks apply -> 409 RUN_NOT_COMPLETED
    db.jdbc.update("update simulation_runs set status='FAILED' where id=?", runId);
    var failedRunResp =
        http(
            op,
            "POST",
            "/api/v1/occ/simulations/recommendations/" + recId + "/apply",
            buildApplyRequest("cmd-failed-run", rec),
            token);
    assertEquals(409, failedRunResp.statusCode(), failedRunResp.body());
    assertEquals("RUN_NOT_COMPLETED", json.object(failedRunResp.body()).get("code"));

    assertEquals(0, db.count("select count(*) from dispatch_orders"));
    assertEquals(0, db.count("select count(*) from processed_commands"));
  }
}
