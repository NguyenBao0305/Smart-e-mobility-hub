package com.room209.semh.service;

import static com.room209.semh.common.Db.id;
import static com.room209.semh.common.Db.map;
import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.api.dto.common.ResourceVersionRef;
import com.room209.semh.api.dto.telemetry.DemoConnectionRequest;
import com.room209.semh.api.dto.telemetry.DemoVerifyRequest;
import com.room209.semh.api.dto.telemetry.TelemetryRequest;
import com.room209.semh.common.enums.TelemetryDeviceType;
import com.room209.semh.common.enums.TelemetryProcessingStatus;
import com.room209.semh.common.enums.TelemetrySource;
import com.room209.semh.common.exception.BusinessException;
import com.room209.semh.integration.PostgresIntegrationTestSupport;
import com.room209.semh.scheduler.IoTDeviceSimulatorJob;
import com.room209.semh.security.CurrentUser.Actor;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class TelemetryServiceTest extends PostgresIntegrationTestSupport {

  @Autowired private TelemetryService telemetry;
  @Autowired private ChargingService charging;
  @Autowired private MonitoringService monitoring;
  @Autowired private AlertService alerts;
  @Autowired private CommandService commands;
  @Autowired private ResourceAllocationService allocation;
  @Autowired private IncidentService incidents;
  @Autowired private ReservationService reservations;
  @Autowired private TripService trips;

  private static final Actor OPERATOR = new Actor(2L, "Operator", "Trần Minh");
  private static final Actor ADMIN = new Actor(1L, "Admin", "Quản trị viên hiện tại");
  private static final Actor STUDENT = new Actor(3L, "Student", "Nguyễn An");

  @AfterEach
  void resetAutoHeartbeatState() {
    if (Boolean.TRUE.equals(telemetry.getHeartbeatStatus().get("enabled"))) {
      try {
        telemetry.setHeartbeatEnabled(OPERATOR, false);
      } catch (Exception ignored) {
      }
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void chainOfResponsibilityHandlesAppliedDuplicateStaleHoldProtectedAndRejectedInvalid() {
    clock.advance(1);
    OffsetDateTime t1 = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);

    // 1. APPLIED
    var validReq =
        new TelemetryRequest(
            "evt-chain-1",
            TelemetryDeviceType.VEHICLE,
            "E-025",
            "BATTERY_UPDATE",
            t1,
            map("batteryLevel", 64),
            TelemetrySource.IOT);
    var applied = (Map<String, Object>) telemetry.process(2L, validReq);
    assertEquals("APPLIED", applied.get("processingStatus"));
    assertEquals(64, ((Number) db.row("select battery_level from vehicles where id=2").get("battery_level")).intValue());

    // 2. IGNORED_DUPLICATE (same eventId + same payload)
    var duplicate = (Map<String, Object>) telemetry.process(2L, validReq);
    assertEquals("IGNORED_DUPLICATE", duplicate.get("processingStatus"));
    assertEquals("APPLIED", duplicate.get("originalStatus"));

    // Reused eventId with different payload -> 409 EVENT_ID_REUSED
    var conflict =
        new TelemetryRequest(
            "evt-chain-1",
            TelemetryDeviceType.VEHICLE,
            "E-025",
            "BATTERY_UPDATE",
            t1,
            map("batteryLevel", 50),
            TelemetrySource.IOT);
    BusinessException reusedEx =
        assertThrows(BusinessException.class, () -> telemetry.process(2L, conflict));
    assertEquals("EVENT_ID_REUSED", reusedEx.code());

    // 3. IGNORED_STALE (occurredAt <= last_telemetry_at)
    var stale =
        (Map<String, Object>)
            telemetry.process(
                2L,
                new TelemetryRequest(
                    "evt-chain-stale",
                    TelemetryDeviceType.VEHICLE,
                    "E-025",
                    "BATTERY_UPDATE",
                    t1.minusSeconds(5),
                    map("batteryLevel", 10),
                    TelemetrySource.IOT));
    assertEquals("IGNORED_STALE", stale.get("processingStatus"));
    assertEquals(64, ((Number) db.row("select battery_level from vehicles where id=2").get("battery_level")).intValue());

    // 4. IGNORED_HOLD_PROTECTED (CABLE_CONNECTED targeting a held charging point with mismatched sessionId)
    long heldSessionId = seedChargingSession(8L, 1L, 1L, "Scheduled", t1, t1.plusMinutes(30));
    long otherSessionId = seedChargingSession(4L, 1L, 2L, "Scheduled", t1, t1.plusMinutes(30));
    db.jdbc.update(
        "update charging_points set status='Reserved', held_session_id=?, port_ready_at=? where id=1",
        heldSessionId,
        t1);
    clock.advance(1);
    OffsetDateTime t2 = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    var holdProtected =
        (Map<String, Object>)
            telemetry.process(
                2L,
                new TelemetryRequest(
                    "evt-chain-hold",
                    TelemetryDeviceType.CHARGING_POINT,
                    "CP-A01",
                    "CABLE_CONNECTED",
                    t2,
                    map("sessionId", otherSessionId),
                    TelemetrySource.IOT));
    assertEquals("IGNORED_HOLD_PROTECTED", holdProtected.get("processingStatus"));
    assertEquals(heldSessionId, id(db.row("select held_session_id from charging_points where id=1"), "held_session_id"));
    assertFalse(Boolean.TRUE.equals(db.row("select cable_connected from charging_points where id=1").get("cable_connected")));

    // 5. REJECTED_INVALID (DECOMMISSIONED device and unsupported eventType)
    db.jdbc.update("update vehicles set readiness='DECOMMISSIONED' where id=10");
    var rejectedDecomm =
        (Map<String, Object>)
            telemetry.process(
                2L,
                new TelemetryRequest(
                    "evt-chain-decomm",
                    TelemetryDeviceType.VEHICLE,
                    "E-030",
                    "BATTERY_UPDATE",
                    t2,
                    map("batteryLevel", 55),
                    TelemetrySource.IOT));
    assertEquals("REJECTED_INVALID", rejectedDecomm.get("processingStatus"));

    var rejectedUnknownType =
        (Map<String, Object>)
            telemetry.process(
                2L,
                new TelemetryRequest(
                    "evt-chain-unknown",
                    TelemetryDeviceType.VEHICLE,
                    "E-025",
                    "UNSUPPORTED_EVENT_XYZ",
                    t2,
                    map(),
                    TelemetrySource.IOT));
    assertEquals("REJECTED_INVALID", rejectedUnknownType.get("processingStatus"));

    // Stage-1 invalid envelope (blank eventId / future timestamp > 5s) -> 400 INVALID_EVENT
    BusinessException futureEx =
        assertThrows(
            BusinessException.class,
            () ->
                telemetry.process(
                    2L,
                    new TelemetryRequest(
                        "evt-future",
                        TelemetryDeviceType.VEHICLE,
                        "E-025",
                        "BATTERY_UPDATE",
                        t2.plusSeconds(30),
                        map("batteryLevel", 60),
                        TelemetrySource.IOT)));
    assertEquals(400, futureEx.status());
    assertEquals("INVALID_EVENT", futureEx.code());
  }

  @Test
  void notVerifiedDeviceTransitionsToVerifiedUponValidTelemetryAndDemoVerify() throws Exception {
    // E-NEW-01 (id=16) starts NOT_VERIFIED / OutOfService in V2
    var beforeVeh = db.row("select readiness, status, status_reason from vehicles where id=16");
    assertEquals("NOT_VERIFIED", beforeVeh.get("readiness"));
    assertEquals("OutOfService", beforeVeh.get("status"));

    clock.advance(1);
    var res =
        telemetry.processEvent(
            new TelemetryRequest(
                "evt-verify-veh",
                TelemetryDeviceType.VEHICLE,
                "E-NEW-01",
                "BATTERY_UPDATE",
                TelemetrySource.IOT,
                OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS),
                82,
                null,
                null,
                null,
                null,
                null,
                null,
                null));
    assertEquals(TelemetryProcessingStatus.APPLIED, res.processingStatus());

    var afterVeh = db.row("select readiness, status, status_reason, battery_level from vehicles where id=16");
    assertEquals("VERIFIED", afterVeh.get("readiness"));
    assertEquals("Available", afterVeh.get("status"));
    assertEquals("OK", afterVeh.get("status_reason"));
    assertEquals(82, ((Number) afterVeh.get("battery_level")).intValue());

    // CP-NEW-01 (id=14) starts NOT_VERIFIED / OutOfService -> verify via /api/v1/demo/verify as Operator
    HttpClient op = client();
    login(op, "operator.demo@school.example");
    var verifyResp =
        http(
            op,
            "POST",
            "/api/v1/demo/verify",
            new DemoVerifyRequest("cmd-verify-cp-14", "CHARGING_POINT", 14L, 0L, 0L, null),
            csrf(op));
    assertEquals(200, verifyResp.statusCode(), verifyResp.body());
    var afterCp = db.row("select readiness, status, status_reason from charging_points where id=14");
    assertEquals("VERIFIED", afterCp.get("readiness"));
    assertEquals("Available", afterCp.get("status"));
    assertEquals("OK", afterCp.get("status_reason"));
  }

  @Test
  void inUseLowBatterySetsNeedsChargingWithoutEndingActiveTrip() {
    // Student starts a direct-pickup trip on E-025 (id=2)
    var vRef = ref("VEHICLE", 2L);
    var tripView =
        trips.pickup(
            "student.demo@school.example",
            new TripService.Pickup(
                "cmd-pickup-iot-test",
                null,
                "E-025",
                null,
                vRef.expectedResourceVersion(),
                vRef.expectedAllocationVersion()));
    assertEquals("Active", tripView.status());

    clock.advance(1);
    var resp =
        telemetry.processEvent(
            new TelemetryRequest(
                "evt-inuse-low-bat",
                TelemetryDeviceType.VEHICLE,
                "E-025",
                "BATTERY_CRITICAL",
                TelemetrySource.IOT,
                OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS),
                12,
                null,
                null,
                null,
                null,
                null,
                null,
                null));
    assertEquals(TelemetryProcessingStatus.APPLIED, resp.processingStatus());

    var vehRow = db.row("select status, battery_level, needs_charging from vehicles where id=2");
    assertEquals("InUse", vehRow.get("status"), "InUse status must not be overridden during active trip");
    assertEquals(12, ((Number) vehRow.get("battery_level")).intValue());
    assertEquals(Boolean.TRUE, vehRow.get("needs_charging"));

    var tripRow = db.row("select status, ended_at from trips where id=?", tripView.id());
    assertEquals("Active", tripRow.get("status"), "Active trip must remain Active on low battery telemetry");
    assertNull(tripRow.get("ended_at"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void faultTelemetryCreatesIncidentAndInterruptsActiveChargingSession() {
    OffsetDateTime now = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    long sessionId = seedChargingSession(8L, 1L, 1L, "Active", now.minusMinutes(5), now.plusMinutes(25));
    db.jdbc.update(
        "update charging_points set status='Occupied', cable_connected=true, connected_vehicle_id=8,"
            + " held_session_id=?, current_power_kw=7.00 where id=1",
        sessionId);
    db.jdbc.update("update vehicles set status='Charging', cable_connected=true where id=8");

    clock.advance(1);
    var faultResult =
        (Map<String, Object>)
            telemetry.process(
                2L,
                new TelemetryRequest(
                    "evt-cp-fault-1",
                    TelemetryDeviceType.CHARGING_POINT,
                    "CP-A01",
                    "CHARGING_POINT_FAULT",
                    OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS),
                    map("faultCode", "OVER_TEMP_0x99", "faultDescription", "Over-temperature relay trip"),
                    TelemetrySource.IOT));
    assertEquals("APPLIED", faultResult.get("processingStatus"));

    var cpRow = db.row("select status, status_reason, current_power_kw from charging_points where id=1");
    assertEquals("OutOfService", cpRow.get("status"));
    assertEquals("OVER_TEMP_0x99", cpRow.get("status_reason"));
    assertEquals(0, new BigDecimal(cpRow.get("current_power_kw").toString()).signum());

    var sessionRow = db.row("select status, termination_reason from charging_sessions where id=?", sessionId);
    assertEquals("InterruptedByFault", sessionRow.get("status"));
    assertEquals("DEVICE_FAULT", sessionRow.get("termination_reason"));

    assertEquals(
        1,
        db.count(
            "select count(*) from incidents where charging_point_id=1 and error_code='OVER_TEMP_0x99'"
                + " and status='OPEN' and severity='CRITICAL'"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void iotMonitorFeedIsPublicAndDemoEndpointsEnforceModeFlagAndRoleGuards() throws Exception {
    // Seed one telemetry event so feed has non-empty events
    clock.advance(1);
    telemetry.process(
        2L,
        new TelemetryRequest(
            "evt-feed-1",
            TelemetryDeviceType.VEHICLE,
            "E-025",
            "BATTERY_UPDATE",
            OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS),
            map("batteryLevel", 83),
            TelemetrySource.SIMULATED));

    // Public GET /api/v1/iot-monitor/feed without auth -> 200
    HttpClient anon = client();
    var publicFeed =
        http(
            anon,
            "GET",
            "/api/v1/iot-monitor/feed?limit=10&deviceType=VEHICLE&eventType=BATTERY_UPDATE&deviceCode=E-025");
    assertEquals(200, publicFeed.statusCode(), publicFeed.body());
    var feedBody = json.object(publicFeed.body());
    assertEquals("TESTING", feedBody.get("mode"));
    assertEquals(false, feedBody.get("simulatorActive"));
    assertNotNull(feedBody.get("serverTime"));
    assertNotNull(feedBody.get("summary"));
    var events = (List<Map<String, Object>>) feedBody.get("events");
    assertEquals(1, events.size());
    assertEquals("evt-feed-1", events.getFirst().get("eventId"));

    // Unauthenticated /api/v1/demo/* (GET and CSRF-equipped POST) -> 401; missing CSRF -> 403
    assertEquals(401, http(anon, "GET", "/api/v1/demo/heartbeat").statusCode());
    assertEquals(
        401,
        http(anon, "POST", "/api/v1/demo/refresh", map("commandId", "anon-refresh"), csrf(anon))
            .statusCode());
    assertEquals(
        403,
        http(anon, "POST", "/api/v1/demo/refresh", map("commandId", "anon-no-csrf")).statusCode());

    // Student blocked on /api/v1/demo/* (refresh & verify) -> 403
    HttpClient student = client();
    login(student, "student.demo@school.example");
    assertEquals(
        403,
        http(student, "POST", "/api/v1/demo/refresh", map("commandId", "stu-refresh"), csrf(student))
            .statusCode());
    assertEquals(
        403,
        http(
                student,
                "POST",
                "/api/v1/demo/verify",
                new DemoVerifyRequest("stu-verify", "CHARGING_POINT", 14L, 0L, 0L, null),
                csrf(student))
            .statusCode());

    // Admin blocked on /api/v1/demo/refresh -> 403, but allowed on /api/v1/demo/verify -> 200 (ADM02)
    HttpClient admin = client();
    login(admin, "admin.demo@school.example");
    assertEquals(
        403,
        http(admin, "POST", "/api/v1/demo/refresh", map("commandId", "adm-refresh"), csrf(admin))
            .statusCode());
    assertEquals(
        200,
        http(
                admin,
                "POST",
                "/api/v1/demo/verify",
                new DemoVerifyRequest("adm-verify", "CHARGING_POINT", 14L, 0L, 0L, null),
                csrf(admin))
            .statusCode());

    // Operator without CSRF -> 403 CSRF_INVALID
    HttpClient op = client();
    login(op, "operator.demo@school.example");
    var noCsrf = http(op, "POST", "/api/v1/demo/refresh", map("commandId", "op-no-csrf"));
    assertEquals(403, noCsrf.statusCode());
    assertEquals("CSRF_INVALID", json.object(noCsrf.body()).get("code"));

    // Operator with CSRF succeeds -> 200
    var opToken = csrf(op);
    clock.advance(1);
    var okRefresh = http(op, "POST", "/api/v1/demo/refresh", map("commandId", "op-refresh-1"), opToken);
    assertEquals(200, okRefresh.statusCode(), okRefresh.body());

    // testing_demo_enabled=false blocks /api/v1/demo/* -> 403 DEMO_FORBIDDEN
    db.jdbc.update("update system_configs set testing_demo_enabled=false where id=1");
    var disabledRefresh =
        http(op, "POST", "/api/v1/demo/refresh", map("commandId", "op-refresh-2"), opToken);
    assertEquals(403, disabledRefresh.statusCode(), disabledRefresh.body());
    assertEquals("DEMO_FORBIDDEN", json.object(disabledRefresh.body()).get("code"));

    var disabledConn =
        http(
            op,
            "POST",
            "/api/v1/demo/connections",
            new DemoConnectionRequest(
                "op-conn-disabled",
                1L,
                1L,
                "CONNECT",
                List.of(ref("VEHICLE", 8L), ref("CHARGING_POINT", 1L))),
            opToken);
    assertEquals(403, disabledConn.statusCode(), disabledConn.body());

    var disabledHeartbeat =
        http(op, "POST", "/api/v1/demo/heartbeat", map("enabled", true), opToken);
    assertEquals(403, disabledHeartbeat.statusCode(), disabledHeartbeat.body());

    // SEMH_MODE=STANDARD blocks demo operations even when testing_demo_enabled=true
    db.jdbc.update("update system_configs set testing_demo_enabled=true where id=1");
    TelemetryService standardModeService =
        new TelemetryService(
            commands,
            allocation,
            db,
            json,
            clock,
            incidents,
            charging,
            reservations,
            audits,
            "STANDARD");
    BusinessException stdEx =
        assertThrows(
            BusinessException.class, () -> standardModeService.refresh(OPERATOR, "std-refresh"));
    assertEquals(403, stdEx.status());
    assertEquals("DEMO_FORBIDDEN", stdEx.code());
  }

  @Test
  void iotDeviceSimulatorJobAdvancesBatteryAndAutoCompletesAt100AndHeartbeatRestoresFreshness() {
    // 1. Mode guards on IoTDeviceSimulatorJob
    IoTDeviceSimulatorJob testingJob =
        new IoTDeviceSimulatorJob(db, telemetry, charging, clock, "TESTING", 1);
    IoTDeviceSimulatorJob standardJob =
        new IoTDeviceSimulatorJob(db, telemetry, charging, clock, "STANDARD", 1);
    IoTDeviceSimulatorJob demoJob =
        new IoTDeviceSimulatorJob(db, telemetry, charging, clock, "DEMO", 1);
    assertFalse(testingJob.isActive());
    assertFalse(standardJob.isActive());
    assertTrue(demoJob.isActive());

    // 2. NIR-07: Active charging session at 98% -> +1% per tick -> auto-completes at 100% -> auto-disconnect
    OffsetDateTime now = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    db.jdbc.update("update vehicles set battery_level=98, status='Charging', cable_connected=true where id=8");
    long sessionId = seedChargingSession(8L, 1L, 1L, "Active", now.minusMinutes(5), now.plusMinutes(25));
    db.jdbc.update(
        "update charging_points set status='Occupied', cable_connected=true, connected_vehicle_id=8,"
            + " held_session_id=?, current_power_kw=7.00 where id=1",
        sessionId);

    // Tick 1: 98 -> 99
    clock.advance(1);
    demoJob.simulateIoTStream();
    assertEquals(99, ((Number) db.row("select battery_level from vehicles where id=8").get("battery_level")).intValue());
    assertEquals("Active", db.row("select status from charging_sessions where id=?", sessionId).get("status"));

    // Tick 2: 99 -> 100 and auto-complete
    clock.advance(1);
    demoJob.simulateIoTStream();
    assertEquals(100, ((Number) db.row("select battery_level from vehicles where id=8").get("battery_level")).intValue());
    var completed = db.row("select status, termination_reason from charging_sessions where id=?", sessionId);
    assertEquals("Completed", completed.get("status"));
    assertEquals("BATTERY_TARGET_REACHED", completed.get("termination_reason"));
    assertEquals(0, new BigDecimal(db.row("select current_power_kw from charging_points where id=1").get("current_power_kw").toString()).signum());

    // Tick 3 after 3s idle cable grace -> autoDisconnect unplugs cable
    clock.advance(3);
    demoJob.simulateIoTStream();
    var pointAfter = db.row("select status, cable_connected, held_session_id from charging_points where id=1");
    assertEquals("Available", pointAfter.get("status"));
    assertEquals(Boolean.FALSE, pointAfter.get("cable_connected"));
    assertNull(pointAfter.get("held_session_id"));
    assertEquals("Available", db.row("select status from vehicles where id=8").get("status"));

    // 3. NIR-08 & NFR-03: Hub 1 becomes STALE_DATA after >10m while Hubs 2-4 stay VALID; OPEN alerts preserved
    db.jdbc.update(
        "insert into operational_alerts(hub_id, resource_category, status, occupancy_percent,"
            + " threshold_percent, config_version) values (1, 'PARKING', 'OPEN', 88.00, 85, 1)");
    clock.advance(601);
    OffsetDateTime freshNow = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    db.jdbc.update("update hubs set last_telemetry_at=? where id in (2,3,4)", freshNow);
    db.jdbc.update("update vehicles set last_telemetry_at=? where current_hub_id in (2,3,4)", freshNow);
    db.jdbc.update("update charging_points set last_telemetry_at=? where hub_id in (2,3,4)", freshNow);
    db.jdbc.update("update parking_spaces set last_updated_at=? where hub_id in (2,3,4)", freshNow);

    var staleOverview = monitoring.overview(null);
    var hub1Stale = staleOverview.hubs().stream().filter(h -> h.hubId() == 1L).findFirst().orElseThrow();
    var hub2Fresh = staleOverview.hubs().stream().filter(h -> h.hubId() == 2L).findFirst().orElseThrow();
    assertNull(hub1Stale.parking().percent());
    assertEquals("STALE_DATA", hub1Stale.parking().reason());
    assertNull(hub1Stale.charging().percent());
    assertEquals("STALE_DATA", hub1Stale.charging().reason());
    assertNotNull(hub2Fresh.parking().percent(), "NFR-03: healthy hubs must stay VALID");
    assertNotNull(hub2Fresh.charging().percent());

    alerts.evaluate();
    assertEquals(
        1,
        db.count(
            "select count(*) from operational_alerts where hub_id=1 and resource_category='PARKING' and status='OPEN'"),
        "NFR-03: OPEN safety alerts must not be auto-resolved when hub telemetry is stale");

    // Scheduled auto-heartbeat refreshes Hub 1 back to VALID
    telemetry.setHeartbeatEnabled(OPERATOR, true);
    clock.advance(60);
    telemetry.scheduledAutoHeartbeat();

    var recovered = monitoring.overview(1L).hubs().getFirst();
    assertNotNull(recovered.parking().percent());
    assertEquals("VALID", recovered.parking().quality());
    assertNotNull(recovered.charging().percent());
    assertEquals("VALID", recovered.charging().quality());
    assertTrue(((Number) telemetry.getHeartbeatStatus().get("count")).intValue() >= 2);
  }

  private long seedChargingSession(
      long vehicleId,
      long hubId,
      long pointId,
      String status,
      OffsetDateTime start,
      OffsetDateTime end) {
    return new TransactionTemplate(manager)
        .execute(
            tx -> {
              long allocId =
                  db.jdbc.queryForObject(
                      "insert into resource_allocations(hold_id, resource_type, resource_id,"
                          + " owner_user_id, allocation_mode, source_use_case, start_time, end_time,"
                          + " status) values (?, 'CHARGING_POINT', ?, 3, 'IMMEDIATE', 'UC20', ?, ?,"
                          + " 'ACTIVE') returning id",
                      Long.class,
                      "hold-" + UUID.randomUUID().toString().substring(0, 12),
                      pointId,
                      start,
                      end);
              long sessionId =
                  db.jdbc.queryForObject(
                      "insert into charging_sessions(code, vehicle_id, user_id, hub_id,"
                          + " charging_point_id, allocation_id, request_source, status,"
                          + " battery_at_request, urgency_factor, scheduled_start_time,"
                          + " scheduled_end_time, queued_at)"
                          + " values (?, ?, 3, ?, ?, ?, 'AUTO_HUB_SCAN', ?, 50, 0.40, ?, ?, ?) returning id",
                      Long.class,
                      "CS-TEST-" + UUID.randomUUID().toString().substring(0, 12),
                      vehicleId,
                      hubId,
                      pointId,
                      allocId,
                      status,
                      start,
                      end,
                      start.minusMinutes(1));
              db.jdbc.update(
                  "update resource_allocations set reference_id=? where id=?", sessionId, allocId);
              return sessionId;
            });
  }
}
