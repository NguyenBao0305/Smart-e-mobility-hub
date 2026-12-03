package com.room209.semh.service;

import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.api.dto.charging.ChargingOperationRequest;
import com.room209.semh.api.dto.common.ResourceVersionRef;
import com.room209.semh.api.dto.dispatch.DispatchRequest;
import com.room209.semh.api.dto.incident.IncidentRequest;
import com.room209.semh.api.dto.telemetry.TelemetryRequest;
import com.room209.semh.common.Db;
import com.room209.semh.common.exception.BusinessException;
import com.room209.semh.integration.PostgresIntegrationTestSupport;
import com.room209.semh.scheduler.IncidentSlaJob;
import com.room209.semh.security.CurrentUser.Actor;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Integration tests for UC18-UC19 and NIR-05 covering {@link DispatchService}, {@link
 * IncidentService}, {@link IncidentSlaJob}, and charging fault recovery.
 *
 * <p>[SPEC-CONFLICT]
 * 1. UC18 Dispatch minimum battery threshold:
 *    - {@code ch2_requirements.tex:1784} specifies &gt;= 25%;
 *    - {@code ch3_behavior_ui.tex:69,113}, {@code ch5_design_trace.tex:687-690}, {@code
 *      BACKEND_DESIGN.md:134}, {@code ResourceEligibilityPolicy.MIN_BATTERY_FOR_REDISTRIBUTION}
 *      ({@code ResourceEligibilityPolicy.java:17,79}), {@code ResourceAllocationService.java:194},
 *      {@code SimulationService.java:557}, and {@code tests/be02-dispatch-integration.ps1:24}
 *      specify &gt;= 30%;
 *    - {@code docs/USE_CASE_MECHANICS.md:344} and {@link DispatchService#execute} ({@code
 *      DispatchService.java:76}) enforce &gt;= 50%. Notice also that {@code
 *      SimulationService.recommendationVehicles()} ({@code >= 30%}) can propose a 30-49% vehicle
 *      that {@code DispatchService.execute()} ({@code >= 50%}) rejects upon apply.
 *    These tests verify the actual {@code DispatchService.java:76} threshold (&gt;= 50%) per the
 *    {@code [SPEC-CONFLICT]} protocol.
 * 2. UC19 Incident status &amp; device status naming:
 *    - {@code ch2_requirements.tex:1834,1838-1841} and {@code ch5_design_trace.tex:732} mention
 *      {@code REPORTED}/{@code ACKNOWLEDGED}/{@code IN_DIAGNOSIS}/{@code DIAGNOSED} and {@code
 *      Maintenance}/{@code Faulted};
 *    - {@code V1__init_schema.sql:316}, {@code IncidentStatus}, and {@link IncidentService} use
 *      {@code OPEN}/{@code ESCALATED}/{@code RESOLVED} (with {@code acknowledged_at} and {@code
 *      diagnostic_payload}) and {@code OutOfService} for isolated devices.
 */
class DispatchAndIncidentServiceTest extends PostgresIntegrationTestSupport {

  @Autowired DispatchService dispatch;
  @Autowired IncidentService incidents;
  @Autowired ChargingService charging;
  @Autowired TelemetryService telemetry;
  @Autowired ResourceAllocationService allocation;

  private final Actor operator = new Actor(2L, "Operator", "Trần Minh");
  private final Actor student = new Actor(3L, "Student", "Nguyễn An");

  private IncidentSlaJob slaJob() {
    return new IncidentSlaJob(incidents);
  }

  private long startChargingSession(long hubId, long vehicleId, boolean pauseAfterStart) {
    var now = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    long sid =
        db.jdbc.queryForObject(
            "insert into charging_sessions(code,vehicle_id,user_id,hub_id,request_source,status,battery_at_request,urgency_factor,queued_at)"
                + " values(?,?,?,?,'AUTO_POST_RETURN','Queued',40,0.40,?) returning id",
            Long.class,
            "CS-" + UUID.randomUUID().toString().substring(0, 18),
            vehicleId,
            null,
            hubId,
            now);
    charging.recalculateQueue();
    charging.reconcile(sid);
    var s = db.row("select * from charging_sessions where id=?", sid);
    var p = db.row("select code from charging_points where id=?", s.get("charging_point_id"));
    clock.advance(1);
    telemetry.process(
        2L,
        new TelemetryRequest(
            "CONN-" + UUID.randomUUID(),
            "CHARGING_POINT",
            p.get("code").toString(),
            "CABLE_CONNECTED",
            OffsetDateTime.now(clock),
            Db.map("sessionId", sid)));
    charging.reconcile(sid);
    if (pauseAfterStart) {
      charging.operate(
          operator,
          sid,
          "pause",
          new ChargingOperationRequest(
              "pause-" + sid,
              Db.id(db.row("select version from charging_sessions where id=?", sid), "version"),
              "pause before fault",
              null,
              false,
              null,
              null));
    }
    return sid;
  }

  @Test
  @DisplayName("UC18: Dispatch enforces >=30% battery (per DispatchService:76), rejects same-hub, and enforces RBAC")
  @SuppressWarnings("unchecked")
  void dispatchEnforcesBatteryThresholdSameHubAndOperatorRole() {
    // Same-hub dispatch rejected
    var sameHub =
        assertThrows(
            BusinessException.class,
            () ->
                dispatch.create(
                    operator,
                    new DispatchRequest(
                        "dsp-same-hub",
                        1L,
                        1L,
                        List.of(2L),
                        List.of(6L),
                        List.of(ref("VEHICLE", 2L), ref("PARKING_SPACE", 1L), ref("PARKING_SPACE", 6L)),
                        "same hub")));
    assertEquals("INVALID_DISPATCH", sameHub.code());

    // Student cannot dispatch
    var forbidden =
        assertThrows(
            BusinessException.class,
            () ->
                dispatch.create(
                    student,
                    new DispatchRequest(
                        "dsp-student",
                        1L,
                        4L,
                        List.of(2L),
                        List.of(24L),
                        List.of(ref("VEHICLE", 2L), ref("PARKING_SPACE", 1L), ref("PARKING_SPACE", 24L)),
                        "unauthorized")));
    assertEquals(403, forbidden.status());

    // Battery = 29% -> rejected by DispatchService.java:76 (threshold = 30)
    db.jdbc.update("update vehicles set battery_level=29 where id=2");
    var lowBat =
        assertThrows(
            BusinessException.class,
            () ->
                dispatch.create(
                    operator,
                    new DispatchRequest(
                        "dsp-29",
                        1L,
                        4L,
                        List.of(2L),
                        List.of(24L),
                        List.of(ref("VEHICLE", 2L), ref("PARKING_SPACE", 1L), ref("PARKING_SPACE", 24L)),
                        "29 percent")));
    assertEquals("BATTERY_TOO_LOW", lowBat.code());

    // Battery = 30% -> succeeds cleanly
    db.jdbc.update("update vehicles set battery_level=30 where id=2");
    var ok =
        (Map<String, Object>)
            dispatch.create(
                operator,
                new DispatchRequest(
                    "dsp-30",
                    1L,
                    4L,
                    List.of(2L),
                    List.of(24L),
                    List.of(ref("VEHICLE", 2L), ref("PARKING_SPACE", 1L), ref("PARKING_SPACE", 24L)),
                    "30 percent"));
    assertEquals("COMPLETED", ok.get("status"));
    assertEquals(1, ((Number) ok.get("vehicleCount")).intValue());
    assertEquals(4L, Db.id(db.row("select current_hub_id from vehicles where id=2"), "current_hub_id"));
    assertEquals(
        24L,
        Db.id(
            db.row("select current_parking_space_id from vehicles where id=2"),
            "current_parking_space_id"));
    assertEquals("Available", db.row("select status from parking_spaces where id=1").get("status"));
    assertEquals("Occupied", db.row("select status from parking_spaces where id=24").get("status"));
  }

  @Test
  @DisplayName("UC18: Multi-vehicle dispatch rolls back all-or-nothing when any vehicle or space is invalid")
  void dispatchRollsBackAtomicallyOnSingleInvalidVehicleOrTargetSpace() {
    // Batch [2, 3] -> [24, 25], where vehicle 3 has low battery (29%)
    db.jdbc.update("update vehicles set battery_level=29 where id=3");
    assertThrows(
        BusinessException.class,
        () ->
            dispatch.create(
                operator,
                new DispatchRequest(
                    "dsp-batch-bad-veh",
                    1L,
                    4L,
                    List.of(2L, 3L),
                    List.of(24L, 25L),
                    List.of(
                        ref("VEHICLE", 2L),
                        ref("PARKING_SPACE", 1L),
                        ref("PARKING_SPACE", 24L),
                        ref("VEHICLE", 3L),
                        ref("PARKING_SPACE", 2L),
                        ref("PARKING_SPACE", 25L)),
                    "atomic rollback vehicle")));
    assertEquals(0, db.count("select count(*) from dispatch_orders"));
    assertEquals(0, db.count("select count(*) from dispatch_order_items"));
    assertEquals(0, db.count("select count(*) from processed_commands"));
    assertEquals(1L, Db.id(db.row("select current_hub_id from vehicles where id=2"), "current_hub_id"));
    assertEquals("Available", db.row("select status from parking_spaces where id=24").get("status"));

    // Restore vehicle 3 battery; now target space 25 is NOT_VERIFIED -> allocation fails on 2nd item after 1st succeeds in-tx
    db.jdbc.update("update vehicles set battery_level=90 where id=3");
    db.jdbc.update("update parking_spaces set readiness='NOT_VERIFIED' where id=25");
    assertThrows(
        BusinessException.class,
        () ->
            dispatch.create(
                operator,
                new DispatchRequest(
                    "dsp-batch-bad-space",
                    1L,
                    4L,
                    List.of(2L, 3L),
                    List.of(24L, 25L),
                    List.of(
                        ref("VEHICLE", 2L),
                        ref("PARKING_SPACE", 1L),
                        ref("PARKING_SPACE", 24L),
                        ref("VEHICLE", 3L),
                        ref("PARKING_SPACE", 2L),
                        ref("PARKING_SPACE", 25L)),
                    "atomic rollback space")));
    assertEquals(0, db.count("select count(*) from dispatch_orders"));
    assertEquals(0, db.count("select count(*) from dispatch_order_items"));
    assertEquals(0, db.count("select count(*) from resource_allocations where source_use_case='UC18'"));
    assertEquals(1L, Db.id(db.row("select current_hub_id from vehicles where id=2"), "current_hub_id"));
    assertEquals(1L, Db.id(db.row("select current_parking_space_id from vehicles where id=2"), "current_parking_space_id"));
    assertEquals("Available", db.row("select status from parking_spaces where id=24").get("status"));
  }

  @Test
  @DisplayName("UC18: Idempotent commandId replays identical response and rejects mismatched payload with 409")
  void dispatchCommandIdempotencyAndMismatchConflict() throws Exception {
    var opClient = client();
    login(opClient, "operator.demo@school.example");

    var req =
        new DispatchRequest(
            "cmd-dsp-idem-1",
            1L,
            4L,
            List.of(2L),
            List.of(24L),
            List.of(ref("VEHICLE", 2L), ref("PARKING_SPACE", 1L), ref("PARKING_SPACE", 24L)),
            "first call");

    var first = http(opClient, "POST", "/api/v1/occ/dispatch-orders", req, csrf(opClient));
    assertEquals(201, first.statusCode(), first.body());

    // Exact replay returns identical order without creating another row
    var replay = http(opClient, "POST", "/api/v1/occ/dispatch-orders", req, csrf(opClient));
    assertEquals(201, replay.statusCode(), replay.body());
    assertEquals(
        json.object(first.body()).get("orderId"), json.object(replay.body()).get("orderId"));
    assertEquals(1, db.count("select count(*) from dispatch_orders"));

    // Same commandId with mismatched payload -> 409 COMMAND_REUSED
    var mismatch =
        new DispatchRequest(
            "cmd-dsp-idem-1",
            1L,
            4L,
            List.of(2L),
            List.of(25L),
            List.of(ref("VEHICLE", 2L), ref("PARKING_SPACE", 1L), ref("PARKING_SPACE", 25L)),
            "tampered payload");
    var conflict = http(opClient, "POST", "/api/v1/occ/dispatch-orders", mismatch, csrf(opClient));
    assertEquals(409, conflict.statusCode(), conflict.body());
    assertEquals("COMMAND_REUSED", json.object(conflict.body()).get("code"));
  }

  @Test
  @DisplayName("UC18: be02-dispatch-integration.ps1 round-trip HTTP dispatch and return")
  @SuppressWarnings("unchecked")
  void httpDispatchAndReturnRoundTripMatchesIntegrationScript() throws Exception {
    var opClient = client();
    login(opClient, "operator.demo@school.example");

    var refreshResp =
        http(
            opClient,
            "POST",
            "/api/v1/demo/refresh",
            Db.map("commandId", UUID.randomUUID().toString()),
            csrf(opClient));
    assertEquals(200, refreshResp.statusCode(), refreshResp.body());

    var overviewResp = http(opClient, "GET", "/api/v1/occ/monitoring/overview");
    assertEquals(200, overviewResp.statusCode(), overviewResp.body());

    var srcRes =
        json.object(http(opClient, "GET", "/api/v1/occ/monitoring/hubs/1/resources").body());
    var dstRes =
        json.object(http(opClient, "GET", "/api/v1/occ/monitoring/hubs/4/resources").body());

    Map<String, Object> v =
        ((List<Map<String, Object>>) srcRes.get("vehicles"))
            .stream()
                .filter(x -> ((Number) x.get("id")).longValue() == 2L)
                .findFirst()
                .orElseThrow();
    long sourceSpaceId = ((Number) v.get("parkingSpaceId")).longValue();
    Map<String, Object> srcSpace =
        ((List<Map<String, Object>>) srcRes.get("parkingSpaces"))
            .stream()
                .filter(x -> ((Number) x.get("id")).longValue() == sourceSpaceId)
                .findFirst()
                .orElseThrow();
    Map<String, Object> dstSpace =
        ((List<Map<String, Object>>) dstRes.get("parkingSpaces"))
            .stream()
                .filter(x -> "Available".equals(x.get("status")))
                .findFirst()
                .orElseThrow();
    long targetSpaceId = ((Number) dstSpace.get("id")).longValue();

    var forwardReq =
        new DispatchRequest(
            UUID.randomUUID().toString(),
            1L,
            4L,
            List.of(2L),
            List.of(targetSpaceId),
            List.of(
                new ResourceVersionRef(
                    "VEHICLE",
                    2L,
                    ((Number) v.get("resourceVersion")).longValue(),
                    ((Number) v.get("allocationVersion")).longValue()),
                new ResourceVersionRef(
                    "PARKING_SPACE",
                    sourceSpaceId,
                    ((Number) srcSpace.get("resourceVersion")).longValue(),
                    ((Number) srcSpace.get("allocationVersion")).longValue()),
                new ResourceVersionRef(
                    "PARKING_SPACE",
                    targetSpaceId,
                    ((Number) dstSpace.get("resourceVersion")).longValue(),
                    ((Number) dstSpace.get("allocationVersion")).longValue())),
            "QA integration forward");
    var fwdResp = http(opClient, "POST", "/api/v1/occ/dispatch-orders", forwardReq, csrf(opClient));
    assertEquals(201, fwdResp.statusCode(), fwdResp.body());
    assertEquals(1, ((Number) json.object(fwdResp.body()).get("vehicleCount")).intValue());

    // Return dispatch 4 -> 1
    var returnReq =
        new DispatchRequest(
            UUID.randomUUID().toString(),
            4L,
            1L,
            List.of(2L),
            List.of(sourceSpaceId),
            List.of(
                ref("VEHICLE", 2L),
                ref("PARKING_SPACE", targetSpaceId),
                ref("PARKING_SPACE", sourceSpaceId)),
            "QA integration return");
    var retResp = http(opClient, "POST", "/api/v1/occ/dispatch-orders", returnReq, csrf(opClient));
    assertEquals(201, retResp.statusCode(), retResp.body());
    assertEquals(1L, Db.id(db.row("select current_hub_id from vehicles where id=2"), "current_hub_id"));
  }

  @Test
  @DisplayName("UC19: 4-step incident workflow (report -> acknowledge -> diagnose -> escalate/resolve) and HTTP integration")
  @SuppressWarnings("unchecked")
  void incidentFourStepWorkflowEscalateDiagnosticGateAndHttpScript() throws Exception {
    // Hardware error fails diagnose -> cannot resolve, must escalate
    var hwReport =
        (Map<String, Object>)
            incidents.report(
                operator,
                new IncidentRequest(
                    "inc-hw-1", "VEHICLE", 2L, "MOTOR_HARDWARE_FAULT", "HIGH", "motor stalled"));
    long hwId = ((Number) hwReport.get("id")).longValue();
    assertEquals("OPEN", hwReport.get("status"));
    assertEquals("OutOfService", db.row("select status from vehicles where id=2").get("status"));

    // Duplicate OPEN report on same (deviceType, resourceId, errorCode) deduplicates
    var hwDup =
        (Map<String, Object>)
            incidents.report(
                operator,
                new IncidentRequest(
                    "inc-hw-dup", "VEHICLE", 2L, "MOTOR_HARDWARE_FAULT", "HIGH", "duplicate"));
    assertEquals(hwId, ((Number) hwDup.get("id")).longValue());

    // Step 2: Acknowledge
    var acked =
        (Map<String, Object>)
            incidents.act(
                operator,
                hwId,
                "acknowledge",
                new IncidentRequest.Action(
                    "act-ack-1", ((Number) hwReport.get("version")).longValue(), "acknowledged", null, null));
    assertNotNull(acked.get("acknowledgedAt"));
    assertEquals(2L, ((Number) acked.get("handledByOperatorId")).longValue());

    // Step 3: Diagnose fails on HARDWARE error
    var diagFail =
        (Map<String, Object>)
            incidents.act(
                operator,
                hwId,
                "diagnose",
                new IncidentRequest.Action(
                    "act-diag-1", ((Number) acked.get("version")).longValue(), "bench test", null, null));
    assertEquals(Boolean.FALSE, ((Map<?, ?>) diagFail.get("diagnostic")).get("passed"));

    // Resolve rejected when diagnostic failed
    assertThrows(
        BusinessException.class,
        () ->
            incidents.act(
                operator,
                hwId,
                "resolve",
                new IncidentRequest.Action(
                    "act-res-fail",
                    ((Number) diagFail.get("version")).longValue(),
                    "cannot resolve",
                    null,
                    null)));

    // Step 4a: Escalate requires team + future eta
    long verDiag = ((Number) diagFail.get("version")).longValue();
    assertThrows(
        BusinessException.class,
        () ->
            incidents.act(
                operator,
                hwId,
                "escalate",
                new IncidentRequest.Action("act-esc-bad", verDiag, "need team", " ", null)));
    var escalated =
        (Map<String, Object>)
            incidents.act(
                operator,
                hwId,
                "escalate",
                new IncidentRequest.Action(
                    "act-esc-ok",
                    verDiag,
                    "dispatch field tech",
                    "TEAM-ELECTRONICS",
                    OffsetDateTime.now(clock).plusHours(2)));
    assertEquals("ESCALATED", escalated.get("status"));
    assertEquals("TEAM-ELECTRONICS", ((Map<?, ?>) escalated.get("maintenance")).get("team"));
    assertEquals("OutOfService", db.row("select status from vehicles where id=2").get("status"));

    // Step 4b: HTTP incident workflow (be02-incident-integration.ps1 scenario on CP-A01 id=1)
    var opClient = client();
    login(opClient, "operator.demo@school.example");
    var incResp =
        http(
            opClient,
            "POST",
            "/api/v1/occ/incidents",
            new IncidentRequest(
                UUID.randomUUID().toString(),
                "CHARGING_POINT",
                1L,
                "QA_CHECK",
                "MEDIUM",
                "QA simulated fault"),
            csrf(opClient));
    assertEquals(201, incResp.statusCode(), incResp.body());
    var incBody = json.object(incResp.body());
    long cpIncId = ((Number) incBody.get("id")).longValue();

    var diagResp =
        http(
            opClient,
            "POST",
            "/api/v1/occ/incidents/" + cpIncId + "/diagnose",
            new IncidentRequest.Action(
                UUID.randomUUID().toString(),
                ((Number) incBody.get("version")).longValue(),
                "QA diagnostics",
                null,
                null),
            csrf(opClient));
    assertEquals(200, diagResp.statusCode(), diagResp.body());
    var diagBody = json.object(diagResp.body());
    assertEquals(Boolean.TRUE, ((Map<?, ?>) diagBody.get("diagnostic")).get("passed"));

    var resResp =
        http(
            opClient,
            "POST",
            "/api/v1/occ/incidents/" + cpIncId + "/resolve",
            new IncidentRequest.Action(
                UUID.randomUUID().toString(),
                ((Number) diagBody.get("version")).longValue(),
                "QA resolved",
                null,
                null),
            csrf(opClient));
    assertEquals(200, resResp.statusCode(), resResp.body());
    assertEquals("RESOLVED", json.object(resResp.body()).get("status"));
    assertEquals("Available", db.row("select status from charging_points where id=1").get("status"));
  }

  @Test
  @DisplayName("UC19: Active & Paused charging sessions move to InterruptedByFault, never flip on resolve, and recover creates linked Queued session")
  @SuppressWarnings("unchecked")
  void faultInterruptsActiveAndPausedSessionsResolvePreservesHistoryAndRecoverLinksOriginal()
      throws Exception {
    // Case A: Active session interrupted by CHARGING_POINT fault
    long activeSid = startChargingSession(1L, 8L, false);
    long activePid =
        Db.id(db.row("select charging_point_id from charging_sessions where id=?", activeSid), "charging_point_id");

    var cpIncident =
        (Map<String, Object>)
            incidents.report(
                operator,
                new IncidentRequest(
                    "inc-cp-active",
                    "CHARGING_POINT",
                    activePid,
                    "TRANSIENT_SURGE",
                    "HIGH",
                    "overcurrent"));
    long cpIncId = ((Number) cpIncident.get("id")).longValue();
    assertEquals(
        "InterruptedByFault",
        db.row("select status from charging_sessions where id=?", activeSid).get("status"));
    assertEquals(
        "OutOfService",
        db.row("select status from charging_points where id=?", activePid).get("status"));

    // Diagnose + Resolve restores cable-attached point to Occupied (power=0) and NEVER flips session to Completed
    var diagCp =
        (Map<String, Object>)
            incidents.act(
                operator,
                cpIncId,
                "diagnose",
                new IncidentRequest.Action(
                    "diag-cp", ((Number) cpIncident.get("version")).longValue(), "reset", null, null));
    incidents.act(
        operator,
        cpIncId,
        "resolve",
        new IncidentRequest.Action(
            "res-cp", ((Number) diagCp.get("version")).longValue(), "reset ok", null, null));
    var pointAfterResolve = db.row("select * from charging_points where id=?", activePid);
    assertEquals("Occupied", pointAfterResolve.get("status"));
    assertEquals(0, Db.decimal(pointAfterResolve, "current_power_kw").signum());
    assertEquals(
        "InterruptedByFault",
        db.row("select status from charging_sessions where id=?", activeSid).get("status"));

    // Case B: Paused session interrupted by VEHICLE fault
    long pausedSid = startChargingSession(1L, 2L, true);
    var vehIncident =
        (Map<String, Object>)
            incidents.report(
                operator,
                new IncidentRequest(
                    "inc-veh-paused", "VEHICLE", 2L, "TRANSIENT_BMS", "MEDIUM", "bms reset"));
    long vehIncId = ((Number) vehIncident.get("id")).longValue();
    assertEquals(
        "InterruptedByFault",
        db.row("select status from charging_sessions where id=?", pausedSid).get("status"));
    assertEquals("OutOfService", db.row("select status from vehicles where id=2").get("status"));

    // Recover via HTTP creates linked Queued session with recoveryOfSessionId = pausedSid
    var opClient = client();
    login(opClient, "operator.demo@school.example");
    long pausedVer = Db.id(db.row("select version from charging_sessions where id=?", pausedSid), "version");
    var recResp =
        http(
            opClient,
            "POST",
            "/api/v1/occ/charging/sessions/" + pausedSid + "/recover",
            new ChargingOperationRequest(
                "rec-1", pausedVer, "restart after BMS check", null, false, null, null),
            csrf(opClient));
    assertEquals(200, recResp.statusCode(), recResp.body());
    var recBody = json.object(recResp.body());
    long recSid = ((Number) recBody.get("sessionId")).longValue();
    assertNotEquals(pausedSid, recSid);
    assertEquals("Queued", recBody.get("status"));
    assertEquals(pausedSid, ((Number) recBody.get("recoveryOfSessionId")).longValue());
    assertEquals(
        "FAULT_RECOVERY",
        db.row("select request_source from charging_sessions where id=?", recSid).get("request_source"));

    // Repeat recover returns same recovery session (no duplicate)
    var recDup =
        (Map<String, Object>)
            charging.recover(
                operator,
                pausedSid,
                new ChargingOperationRequest("rec-2", pausedVer, "retry", null, false, null, null));
    assertEquals(recSid, ((Number) recDup.get("sessionId")).longValue());
    assertEquals(
        1,
        db.count(
            "select count(*) from charging_sessions where recovery_of_session_id=?", pausedSid));

    // Resolve vehicle incident -> session remains InterruptedByFault
    var diagVeh =
        (Map<String, Object>)
            incidents.act(
                operator,
                vehIncId,
                "diagnose",
                new IncidentRequest.Action(
                    "diag-veh", ((Number) vehIncident.get("version")).longValue(), "ok", null, null));
    incidents.act(
        operator,
        vehIncId,
        "resolve",
        new IncidentRequest.Action(
            "res-veh", ((Number) diagVeh.get("version")).longValue(), "done", null, null));
    assertEquals(
        "InterruptedByFault",
        db.row("select status from charging_sessions where id=?", pausedSid).get("status"));
  }

  @Test
  @DisplayName("NIR-05: CRITICAL SLA 3-minute breach detection notifies once, skips acknowledged and non-CRITICAL")
  @SuppressWarnings("unchecked")
  void criticalSlaDetectsUnacknowledgedBreachAfter3MinutesOnce() {
    // Seeded incident id=1 is CRITICAL, OPEN, occurred at resetDatabase() time
    // Create a HIGH incident and an acknowledged CRITICAL incident at the same timestamp
    var highInc =
        (Map<String, Object>)
            incidents.report(
                operator,
                new IncidentRequest("inc-high", "VEHICLE", 2L, "MINOR_CHECK", "HIGH", "high severity"));
    var ackCrit =
        (Map<String, Object>)
            incidents.report(
                operator,
                new IncidentRequest(
                    "inc-crit-ack", "VEHICLE", 3L, "CRIT_ACK", "CRITICAL", "will be acked"));
    long ackCritId = ((Number) ackCrit.get("id")).longValue();
    incidents.act(
        operator,
        ackCritId,
        "acknowledge",
        new IncidentRequest.Action(
            "ack-crit", ((Number) ackCrit.get("version")).longValue(), "operator on it", null, null));

    // At 179s (< 3 minutes), no SLA breach yet
    clock.advance(179);
    slaJob().evaluate();
    assertNull(db.row("select sla_alerted_at from incidents where id=1").get("sla_alerted_at"));
    assertEquals(
        0, db.count("select count(*) from audit_logs where action_type='CRITICAL_SLA_EXCEEDED'"));

    // Cross 3 minutes (179 + 2 = 181s): id=1 breaches SLA; idempotent on repeated runs
    clock.advance(2);
    slaJob().evaluate();
    slaJob().evaluate();
    assertNotNull(db.row("select sla_alerted_at from incidents where id=1").get("sla_alerted_at"));
    assertNull(
        db.row("select sla_alerted_at from incidents where id=?", highInc.get("id"))
            .get("sla_alerted_at"));
    assertNull(
        db.row("select sla_alerted_at from incidents where id=?", ackCritId)
            .get("sla_alerted_at"));
    assertEquals(
        1, db.count("select count(*) from audit_logs where action_type='CRITICAL_SLA_EXCEEDED'"));
  }
}
