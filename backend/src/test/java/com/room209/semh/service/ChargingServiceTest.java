package com.room209.semh.service;

import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.api.controller.ChargingController.ChargingReorderRequest;
import com.room209.semh.api.dto.charging.ChargingOperationRequest;
import com.room209.semh.api.dto.charging.ChargingRequest;
import com.room209.semh.api.dto.telemetry.DemoConnectionRequest;
import com.room209.semh.api.dto.telemetry.TelemetryRequest;
import com.room209.semh.common.Db;
import com.room209.semh.common.enums.TelemetryDeviceType;
import com.room209.semh.common.enums.TelemetrySource;
import com.room209.semh.common.exception.BusinessException;
import com.room209.semh.integration.PostgresIntegrationTestSupport;
import com.room209.semh.scheduler.ChargingSchedulingJob;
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
 * Integration tests for UC10A/B, UC20A/B/C, and NIR-02..04 covering {@link ChargingService},
 * {@link ChargingSchedulingJob}, and charging/cable HTTP endpoints.
 *
 * <p>[SPEC-CONFLICT]
 * 1. UC10A request status &amp; battery gate: {@code ch2_requirements.tex:1367-1368,1420-1421} puts
 *    student mid-trip requests in {@code Queued} -> {@code Scheduled} (no &lt;80% gate), whereas
 *    {@code ch3_behavior_ui.tex:101} and {@code ch5_design_trace.tex:523-526} state {@code
 *    PendingApproval}, &lt;80% battery, and HTTP 409 on duplicate; {@code API_CONTRACT.md:48} and
 *    {@code ch2_requirements.tex:1469} allow returning the existing session without creating a
 *    duplicate, which matches {@link ChargingService#request}.
 * 2. UC10B/UC20 threshold: {@code ch2_requirements.tex:1875} mentions &lt;25% while {@code
 *    ch2_requirements.tex:1360,1457}, {@code ch3_behavior_ui.tex:117}, and {@link
 *    ChargingService#scanHubsForCharging()} use &lt;80%.
 * 3. Manual recalculate endpoint: {@code ch2_requirements.tex:1867,1879,1899} states no manual
 *    recalculate button exists, whereas {@code API_CONTRACT.md:132} defines {@code POST
 *    /api/v1/occ/charging/recalculate}.
 *
 * <p>[APP-DEFECT] {@code ChargingService.power()} ({@code ChargingService.java:269-271}), {@code
 * ChargingService.windowPower()} ({@code ChargingService.java:273-276}), and {@code
 * ChargingService.start()} ({@code ChargingService.java:601-676}) stub power to 0 / {@code true}
 * and do not enforce {@code hubs.max_power_limit_kw} on {@code resume}/{@code start}.
 */
class ChargingServiceTest extends PostgresIntegrationTestSupport {

  @Autowired ChargingService charging;
  @Autowired TelemetryService telemetry;

  private ChargingSchedulingJob chargingJob() {
    return new ChargingSchedulingJob(charging, db, clock);
  }

  private final Actor operator = new Actor(2L, "Operator", "Trần Minh");
  private final Actor student = new Actor(3L, "Student", "Nguyễn An");
  private final Actor owner = new Actor(4L, "PrivateEVOwner", "Nguyễn An (PEV)");

  private void createActiveTrip(long userId, long vehicleId, long hubId, long sourceSpaceId) {
    var now = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    long aid =
        db.jdbc.queryForObject(
            "insert into"
                + " resource_allocations(hold_id,resource_type,resource_id,owner_user_id,allocation_mode,source_use_case,start_time,end_time,status)"
                + " values(?,'VEHICLE',?,?,'IMMEDIATE','UC08',?,?,'CONSUMED') returning id",
            Long.class,
            "HOLD-" + UUID.randomUUID(),
            vehicleId,
            userId,
            now.minusMinutes(5),
            now.plusMinutes(5));
    long rid =
        db.jdbc.queryForObject(
            "insert into"
                + " reservations(code,user_id,hub_id,vehicle_id,allocation_id,reservation_type,status,start_time,end_time,expires_at)"
                + " values(?,?,?,?,?,'VEHICLE_DIRECT_PICKUP','Active',?,?,?) returning id",
            Long.class,
            "RV-" + UUID.randomUUID().toString().substring(0, 18),
            userId,
            hubId,
            vehicleId,
            aid,
            now.minusMinutes(5),
            now.plusMinutes(5),
            now.plusMinutes(5));
    db.jdbc.update(
        "insert into trips(code,user_id,vehicle_id,reservation_id,start_hub_id,start_battery_level)"
            + " values(?,?,?,?,?,60)",
        "TR-" + UUID.randomUUID().toString().substring(0, 18),
        userId,
        vehicleId,
        rid,
        hubId);
    db.jdbc.update(
        "update vehicles set status='InUse',current_hub_id=null,current_parking_space_id=null"
            + " where id=?",
        vehicleId);
    db.jdbc.update("update parking_spaces set status='Available' where id=?", sourceSpaceId);
  }

  private long insertQueuedSession(long hubId, long vehicleId, BigDecimal urgency, OffsetDateTime queuedAt) {
    var v = db.row("select owner_user_id, battery_level from vehicles where id=?", vehicleId);
    return db.jdbc.queryForObject(
        "insert into charging_sessions(code,vehicle_id,user_id,hub_id,request_source,status,battery_at_request,urgency_factor,queued_at)"
            + " values(?,?,?,?,'AUTO_POST_RETURN','Queued',?,?,?) returning id",
        Long.class,
        "CS-" + UUID.randomUUID().toString().substring(0, 18),
        vehicleId,
        v.get("owner_user_id"),
        hubId,
        v.get("battery_level"),
        urgency,
        queuedAt);
  }

  private ChargingOperationRequest op(String key, long sid, String reason, boolean withVersions) {
    var s = db.row("select * from charging_sessions where id=?", sid);
    return new ChargingOperationRequest(
        key,
        Db.id(s, "version"),
        reason,
        null,
        false,
        null,
        withVersions
            ? List.of(
                ref("VEHICLE", Db.id(s, "vehicle_id")),
                ref("CHARGING_POINT", Db.id(s, "charging_point_id")))
            : null);
  }

  @SuppressWarnings("unchecked")
  private long startActiveSession(long hubId, long vehicleId) {
    long sid =
        insertQueuedSession(
            hubId,
            vehicleId,
            new BigDecimal("0.40"),
            OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS));
    charging.recalculateQueue();
    charging.reconcile(sid);
    var s = db.row("select * from charging_sessions where id=?", sid);
    long pid = Db.id(s, "charging_point_id");
    var p = db.row("select code from charging_points where id=?", pid);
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
    assertEquals("Active", db.row("select status from charging_sessions where id=?", sid).get("status"));
    return sid;
  }

  @Test
  @DisplayName("UC10A: Student mid-trip request creates Queued, blocks duplicates, and restores InUse on unplug")
  @SuppressWarnings("unchecked")
  void studentMidTripRequestBlocksDuplicatesAndRestoresInUseAfterUnplug() throws Exception {
    // Without active trip -> rejected
    var noTrip =
        assertThrows(
            BusinessException.class,
            () ->
                charging.request(
                    student, new ChargingRequest("req-notrip", 2L, 1L, new BigDecimal("0.50"))));
    assertEquals("ACTIVE_TRIP_REQUIRED", noTrip.code());

    // Private vehicle -> rejected
    var privReq =
        assertThrows(
            BusinessException.class,
            () ->
                charging.request(
                    owner, new ChargingRequest("req-priv", 12L, 1L, new BigDecimal("0.50"))));
    assertEquals("ACTIVE_TRIP_REQUIRED", privReq.code());

    // Start active trip for student on vehicle 5 (E-035, originally Hub 2 space 10)
    createActiveTrip(3L, 5L, 2L, 10L);

    // Target Hub 1 has all charging points OutOfService -> request stays Queued
    db.jdbc.update("update charging_points set status='OutOfService' where hub_id=1");
    var studentClient = client();
    login(studentClient, "student.demo@school.example");
    var reqHttp =
        http(
            studentClient,
            "POST",
            "/api/v1/charging/requests",
            new ChargingRequest("test-create-queued", 5L, 1L, new BigDecimal("0.40")),
            csrf(studentClient));
    assertEquals(201, reqHttp.statusCode(), reqHttp.body());
    var created = json.object(reqHttp.body());
    long sid = ((Number) created.get("sessionId")).longValue();
    assertEquals("Queued", created.get("status"));

    // Duplicate request with a NEW commandId while Queued must NOT create a second session
    var dup =
        (Map<String, Object>)
            charging.request(
                student, new ChargingRequest("req-dup-diff-cmd", 5L, 1L, new BigDecimal("0.90")));
    assertEquals(sid, ((Number) dup.get("sessionId")).longValue());
    assertEquals(1, db.count("select count(*) from charging_sessions where vehicle_id=5"));

    // Restore CP-A01 (id=1), schedule & connect cable via HTTP (test-connect-cable.ps1 scenario), then complete & unplug
    db.jdbc.update("update charging_points set status='Available' where id=1");
    charging.recalculateQueue();
    charging.reconcile(sid);
    assertEquals("Scheduled", db.row("select status from charging_sessions where id=?", sid).get("status"));

    // Duplicate request while Scheduled (cable not yet connected) returns existing session without duplicating
    var dupScheduled =
        (Map<String, Object>)
            charging.request(
                student, new ChargingRequest("req-dup-scheduled", 5L, 1L, new BigDecimal("0.90")));
    assertEquals(sid, ((Number) dupScheduled.get("sessionId")).longValue());
    assertEquals(1, db.count("select count(*) from charging_sessions where vehicle_id=5"));

    clock.advance(1);
    var opClient = client();
    login(opClient, "operator.demo@school.example");
    var connResp =
        http(
            opClient,
            "POST",
            "/api/v1/demo/connections",
            new DemoConnectionRequest(
                "connect-midtrip",
                sid,
                1L,
                "CONNECT",
                List.of(ref("VEHICLE", 5L), ref("CHARGING_POINT", 1L))),
            csrf(opClient));
    assertEquals(200, connResp.statusCode(), connResp.body());
    var sessionResp = http(opClient, "GET", "/api/v1/occ/charging/sessions/" + sid);
    assertEquals(200, sessionResp.statusCode(), sessionResp.body());
    assertEquals("Active", json.object(sessionResp.body()).get("status"));

    // UC10A Exception E2 (ch2_requirements.tex:1428): duplicate request while Active with cable connected is rejected without creating a duplicate
    var dupActiveErr =
        assertThrows(
            BusinessException.class,
            () ->
                charging.request(
                    student, new ChargingRequest("req-dup-active", 5L, 1L, new BigDecimal("0.90"))));
    assertEquals("VEHICLE_UNAVAILABLE", dupActiveErr.code());
    assertEquals(1, db.count("select count(*) from charging_sessions where vehicle_id=5"));

    // Stop and unplug -> vehicle restores to InUse so student can continue trip
    charging.operate(operator, sid, "stop", op("stop-midtrip", sid, "enough charge", false));
    clock.advance(1);
    telemetry.process(
        2L,
        new TelemetryRequest(
            "unplug-midtrip",
            "CHARGING_POINT",
            "CP-A01",
            "CABLE_DISCONNECTED",
            OffsetDateTime.now(clock),
            Map.of()));
    assertEquals("InUse", db.row("select status from vehicles where id=5").get("status"));
    assertEquals("Available", db.row("select status from charging_points where id=1").get("status"));
  }

  @Test
  @DisplayName("UC10B/NIR-02: scanHubsForCharging creates PendingApproval for <80% shared parked vehicles, approve schedules, reject cancels")
  void scanHubsCreatesPendingApprovalAndApproveOrRejectTransitionsCleanly() {
    // Seeded <80% VERIFIED SHARED parked vehicles: 4(75%), 5(70%), 6(65%), 7(60%), 9(70%), 15(72%) = 6
    // Skipped: 2(85%), 3(90%), 8(80%), 10(85%), 16(NOT_VERIFIED), 11(OutOfService), 12(PRIVATE), 13(95%), 14(88%), 1(80%)
    int created = charging.scanHubsForCharging();
    assertEquals(6, created);
    assertEquals(6, db.count("select count(*) from charging_sessions where status='PendingApproval'"));
    assertEquals(0, charging.scanHubsForCharging(), "Repeated scan must be idempotent");
    assertEquals("WaitingForCharge", db.row("select status from vehicles where id=4").get("status"));
    assertEquals("Available", db.row("select status from vehicles where id=2").get("status"));
    assertEquals("Available", db.row("select status from vehicles where id=12").get("status"));

    long sVeh4 =
        db.jdbc.queryForObject(
            "select id from charging_sessions where vehicle_id=4 and status='PendingApproval'",
            Long.class);
    long sVeh5 =
        db.jdbc.queryForObject(
            "select id from charging_sessions where vehicle_id=5 and status='PendingApproval'",
            Long.class);
    long sVeh7 =
        db.jdbc.queryForObject(
            "select id from charging_sessions where vehicle_id=7 and status='PendingApproval'",
            Long.class);

    // Approve when HUB-A has free point -> Queued then immediately Scheduled
    charging.operate(operator, sVeh4, "approve", op("app-4", sVeh4, "approve hub A", false));
    assertEquals(
        "Scheduled", db.row("select status from charging_sessions where id=?", sVeh4).get("status"));

    // Approve when HUB-B points are all busy/OutOfService -> stays Queued
    db.jdbc.update("update charging_points set status='OutOfService' where hub_id=2");
    charging.operate(operator, sVeh5, "approve", op("app-5", sVeh5, "approve hub B", false));
    assertEquals(
        "Queued", db.row("select status from charging_sessions where id=?", sVeh5).get("status"));

    // Reject -> Cancelled
    charging.operate(operator, sVeh7, "reject", op("rej-7", sVeh7, "defer", false));
    assertEquals(
        "Cancelled", db.row("select status from charging_sessions where id=?", sVeh7).get("status"));

    // Approving an already Cancelled session is rejected
    assertThrows(
        BusinessException.class,
        () -> charging.operate(operator, sVeh7, "approve", op("app-7-bad", sVeh7, "invalid", false)));
  }

  @Test
  @DisplayName("UC20A/B/NIR-03: 4-tier priority, 3-weight scoring, reorder, override expiry, and unknown battery fallback")
  void priorityTiersThreeWeightScoringReorderOverrideAndUnknownBatteryFallback() throws Exception {
    // Leave only 1 charging point (CP-A01 id=1) available at HUB-A so queue ordering is observable by slot start time
    db.jdbc.update("update charging_points set status='OutOfService' where hub_id=1 and id<>1");
    var baseTime = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);

    // Vehicles at HUB-A: 2(85%), 3(90%), 4(75%), 8(80%), 10(85%)
    db.jdbc.update("update vehicles set battery_level=15 where id=2");   // Tier 1 (<20%)
    db.jdbc.update("update vehicles set battery_level=40 where id=3");   // Tier 2, high urgency
    db.jdbc.update("update vehicles set battery_level=60 where id=4");   // Tier 2, low urgency
    db.jdbc.update("update vehicles set battery_level=null where id=8"); // Tier 3 (unknown battery)

    long sTier1 = insertQueuedSession(1L, 2L, new BigDecimal("0.20"), baseTime.minusMinutes(10));
    long sTier2High = insertQueuedSession(1L, 3L, new BigDecimal("0.90"), baseTime.minusMinutes(10));
    long sTier2Low = insertQueuedSession(1L, 4L, new BigDecimal("0.10"), baseTime.minusMinutes(10));
    long sUnknown = insertQueuedSession(1L, 8L, new BigDecimal("1.00"), baseTime.minusMinutes(60));

    // Even an emergency override on unknown battery MUST NOT allow scheduling
    charging.operate(
        operator,
        sUnknown,
        "override",
        new ChargingOperationRequest(
            "ovr-unknown", 0L, "try emergency on unknown", 1, true, baseTime.plusHours(2), null));

    charging.recalculateQueue();

    var rowTier1 = db.row("select * from charging_sessions where id=?", sTier1);
    var rowTier2High = db.row("select * from charging_sessions where id=?", sTier2High);
    var rowTier2Low = db.row("select * from charging_sessions where id=?", sTier2Low);
    var rowUnknown = db.row("select * from charging_sessions where id=?", sUnknown);

    assertEquals("Scheduled", rowTier1.get("status"));
    assertEquals("Scheduled", rowTier2High.get("status"));
    assertEquals("Scheduled", rowTier2Low.get("status"));
    assertEquals("Queued", rowUnknown.get("status"));
    assertEquals(0, Db.decimal(rowUnknown, "priority_score").signum());

    // Tier 1 gets earliest window (baseTime), followed by Tier 2 higher 3-weight score, then Tier 2 lower score
    assertTrue(
        Db.time(rowTier1.get("scheduled_start_time"))
            .isBefore(Db.time(rowTier2High.get("scheduled_start_time"))));
    assertTrue(
        Db.time(rowTier2High.get("scheduled_start_time"))
            .isBefore(Db.time(rowTier2Low.get("scheduled_start_time"))));
    assertTrue(
        Db.decimal(rowTier2High, "priority_score")
                .compareTo(Db.decimal(rowTier2Low, "priority_score"))
            > 0);

    // UC20B: Reorder puts sTier2Low first and sTier1 second via emergency override ranks
    charging.reorderQueue(operator, 1L, List.of(sTier2Low, sTier1, sTier2High));
    var reorderedLow = db.row("select * from charging_sessions where id=?", sTier2Low);
    var reorderedTier1 = db.row("select * from charging_sessions where id=?", sTier1);
    assertEquals(1, ((Number) reorderedLow.get("manual_override_rank")).intValue());
    assertEquals(2, ((Number) reorderedTier1.get("manual_override_rank")).intValue());
    assertTrue((Boolean) reorderedLow.get("is_emergency_override"));
    assertTrue(
        Db.time(reorderedLow.get("scheduled_start_time"))
            .isBefore(Db.time(reorderedTier1.get("scheduled_start_time"))));

    // Override validation guards: blank reason and >8h expiry rejected
    assertThrows(
        BusinessException.class,
        () ->
            charging.operate(
                operator,
                sTier1,
                "override",
                new ChargingOperationRequest(
                    "ovr-blank", 1L, " ", 1, true, baseTime.plusHours(1), null)));
    assertThrows(
        BusinessException.class,
        () ->
            charging.operate(
                operator,
                sTier1,
                "override",
                new ChargingOperationRequest(
                    "ovr-toolong", 1L, "too long", 1, true, baseTime.plusHours(9), null)));

    // HTTP POST /api/v1/occ/charging/recalculate & reorder enforcement
    var studentClient = client();
    login(studentClient, "student.demo@school.example");
    assertEquals(
        403,
        http(studentClient, "POST", "/api/v1/occ/charging/recalculate", Map.of(), csrf(studentClient))
            .statusCode());

    var opClient = client();
    login(opClient, "operator.demo@school.example");
    assertEquals(
        403,
        http(opClient, "POST", "/api/v1/occ/charging/recalculate", Map.of(), null).statusCode());

    // Advance past 1-hour reorder override expiry -> recalculate clears expired override flags
    clock.advance(3605);
    var recalcResp =
        http(opClient, "POST", "/api/v1/occ/charging/recalculate", Map.of(), csrf(opClient));
    assertEquals(200, recalcResp.statusCode(), recalcResp.body());
    assertNotNull(json.object(recalcResp.body()).get("configVersion"));
    assertEquals(
        Boolean.FALSE,
        db.row("select is_emergency_override from charging_sessions where id=?", sTier2Low)
            .get("is_emergency_override"));

    // Verify ChargingController reorder endpoint validation/RBAC
    var reorderHttp =
        http(
            opClient,
            "POST",
            "/api/v1/occ/charging/reorder",
            new ChargingReorderRequest(1L, List.of(sTier1)),
            csrf(opClient));
    assertEquals(200, reorderHttp.statusCode(), reorderHttp.body());
  }

  @Test
  @DisplayName("UC20C: Pause keeps Occupied+cableConnected+power=0; Resume keeps same sessionId; Stop keeps Occupied until unplug")
  void pauseResumeStopLifecycleAndPowerBudgetEnforcement() {
    long sid = startActiveSession(1L, 8L);
    var active = db.row("select * from charging_sessions where id=?", sid);
    long pid = Db.id(active, "charging_point_id");

    // Pause retains Occupied + cableConnected=true + current_power_kw=0
    charging.operate(operator, sid, "pause", op("pause-1", sid, "load shedding", false));
    var pausedSession = db.row("select * from charging_sessions where id=?", sid);
    var pausedPoint = db.row("select * from charging_points where id=?", pid);
    assertEquals("Paused", pausedSession.get("status"));
    assertNotNull(pausedSession.get("paused_at"));
    assertEquals("Occupied", pausedPoint.get("status"));
    assertEquals(Boolean.TRUE, pausedPoint.get("cable_connected"));
    assertEquals(0, Db.decimal(pausedPoint, "current_power_kw").signum());
    assertEquals("WaitingForCharge", db.row("select status from vehicles where id=8").get("status"));

    // Resume requires VEHICLE & CHARGING_POINT versions
    assertThrows(
        BusinessException.class,
        () -> charging.operate(operator, sid, "resume", op("resume-no-ver", sid, "resume", false)));

    // Resume within hub maxPowerLimitKw keeps exact same sessionId
    var resumed =
        (Map<?, ?>) charging.operate(operator, sid, "resume", op("resume-ok", sid, "resume", true));
    assertEquals(sid, ((Number) resumed.get("sessionId")).longValue());
    assertEquals("Active", resumed.get("status"));
    assertNull(db.row("select paused_at from charging_sessions where id=?", sid).get("paused_at"));

    // Stop -> Completed keeping Occupied + cableConnected=true until CABLE_DISCONNECTED
    charging.operate(operator, sid, "stop", op("stop-1", sid, "done", false));
    assertEquals("Completed", db.row("select status from charging_sessions where id=?", sid).get("status"));
    var stoppedPoint = db.row("select * from charging_points where id=?", pid);
    assertEquals("Occupied", stoppedPoint.get("status"));
    assertEquals(Boolean.TRUE, stoppedPoint.get("cable_connected"));
    assertEquals(0, Db.decimal(stoppedPoint, "current_power_kw").signum());

    clock.advance(1);
    telemetry.process(
        2L,
        new TelemetryRequest(
            "unplug-stop",
            "CHARGING_POINT",
            stoppedPoint.get("code").toString(),
            "CABLE_DISCONNECTED",
            OffsetDateTime.now(clock),
            Map.of()));
    assertEquals("Available", db.row("select status from charging_points where id=?", pid).get("status"));
    assertEquals(Boolean.FALSE, db.row("select cable_connected from vehicles where id=8").get("cable_connected"));
  }

  @Test
  @DisplayName("UC20C [APP-DEFECT]: Resume must enforce Hub maxPowerLimitKw")
  void resumeMustEnforceHubMaxPowerLimitKw() {
    long sid = startActiveSession(1L, 8L);
    charging.operate(operator, sid, "pause", op("pause-pwr", sid, "test budget", false));
    db.jdbc.update("update hubs set max_power_limit_kw=5.00 where id=1");
    assertThrows(
        BusinessException.class,
        () -> charging.operate(operator, sid, "resume", op("resume-over", sid, "exceeds 5kW", true)),
        "[APP-DEFECT] ChargingService.start()/resume fails to enforce Hub max_power_limit_kw (ChargingService.java:269-276,601-676)");
  }

  @Test
  @DisplayName("NIR-04: 15m no-show grace expires only when port ready, and 100% battery completes session")
  void noShowGraceRequiresReadyPortAndFullBatteryCompletesSession() {
    long sReady =
        insertQueuedSession(
            1L, 2L, new BigDecimal("0.40"), OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS));
    long sOut =
        insertQueuedSession(
            1L, 3L, new BigDecimal("0.40"), OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS));
    charging.recalculateQueue();

    // Ready port gets connection_deadline = port_ready_at + 15m
    charging.reconcile(sReady);
    assertNotNull(
        db.row("select connection_deadline from charging_sessions where id=?", sReady)
            .get("connection_deadline"));
    clock.advance(901);
    charging.reconcile(sReady);
    var expiredReady = db.row("select status, termination_reason from charging_sessions where id=?", sReady);
    assertEquals("Expired", expiredReady.get("status"));
    assertEquals("NO_SHOW", expiredReady.get("termination_reason"));

    // Port OutOfService with no alternative must NOT trigger NO_SHOW
    var rowOut = db.row("select * from charging_sessions where id=?", sOut);
    db.jdbc.update("update charging_points set status='OutOfService',held_session_id=null,port_ready_at=null where hub_id=1");
    charging.reconcile(sOut);
    assertEquals("Scheduled", db.row("select status from charging_sessions where id=?", sOut).get("status"));
    clock.advance(1000); // past scheduled_end_time (30m)
    charging.reconcile(sOut);
    var expiredOut = db.row("select status, termination_reason from charging_sessions where id=?", sOut);
    assertEquals("Expired", expiredOut.get("status"));
    assertEquals("PORT_UNAVAILABLE", expiredOut.get("termination_reason"));

    // Re-enable CP-A01 (and refresh vehicle 4 telemetry after clock advances) for 100% battery completion check
    var freshNow = OffsetDateTime.now(clock);
    db.jdbc.update(
        "update charging_points set status='Available',held_session_id=null,port_ready_at=null,last_telemetry_at=? where id=1",
        freshNow);
    db.jdbc.update("update vehicles set last_telemetry_at=? where id=4", freshNow);
    long sFull = startActiveSession(1L, 4L);
    clock.advance(1);
    telemetry.processEvent(
        new TelemetryRequest(
            "bat-100",
            TelemetryDeviceType.VEHICLE,
            "E-031",
            "BATTERY_UPDATE",
            TelemetrySource.IOT,
            OffsetDateTime.now(clock),
            100,
            null,
            null,
            null,
            null,
            null,
            null,
            null));
    chargingJob().lifecycle();
    var completed = db.row("select status, termination_reason from charging_sessions where id=?", sFull);
    assertEquals("Completed", completed.get("status"));
    assertEquals("BATTERY_TARGET_REACHED", completed.get("termination_reason"));
    var port = db.row("select status, cable_connected, current_power_kw from charging_points where id=1");
    assertEquals("Occupied", port.get("status"));
    assertEquals(Boolean.TRUE, port.get("cable_connected"));
    assertEquals(0, Db.decimal(port, "current_power_kw").signum());
  }
}
