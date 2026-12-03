package com.room209.semh.integration;

import static com.room209.semh.common.Db.*;
import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.api.dto.charging.*;
import com.room209.semh.api.dto.common.*;
import com.room209.semh.api.dto.dispatch.*;
import com.room209.semh.api.dto.incident.*;
import com.room209.semh.api.dto.simulation.*;
import com.room209.semh.api.dto.telemetry.*;
import com.room209.semh.common.*;
import com.room209.semh.common.exception.BusinessException;
import com.room209.semh.security.CurrentUser.Actor;
import com.room209.semh.service.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class Be02OperationsIntegrationTest extends PostgresIntegrationTestSupport {
    @Autowired
    MonitoringService monitoring;
    @Autowired
    AlertService alerts;
    @Autowired
    DispatchService dispatch;
    @Autowired
    ChargingService charging;
    @Autowired
    IncidentService incidents;
    @Autowired
    TelemetryService telemetry;
    @Autowired
    SimulationService simulation;
    @Autowired
    ResourceAllocationService allocation;
    @Autowired
    ReservationService reservations;
    final Actor operator = new Actor(2, "Operator", "Operator");

    @BeforeEach
    void verifySeedPasswords() {
        assertTrue(
                encoder.matches(
                        "Demo@123",
                        db.row("select password_hash from users where id=2").get("password_hash").toString()));
    }

    DispatchRequest dispatchRequest(String key) {
        return new DispatchRequest(
                key,
                1L,
                4L,
                List.of(2L),
                List.of(24L),
                List.of(ref("VEHICLE", 2), ref("PARKING_SPACE", 1), ref("PARKING_SPACE", 24)),
                "test dispatch");
    }

    @Test
    void postgres17MigrationsAndMetrics() {
        assertTrue(db.row("select version() as v").get("v").toString().contains("17.2"));
        var result = monitoring.overview(1L);
        assertNotNull(result.hubs().getFirst().parking().percent());
        assertEquals(5, result.hubs().getFirst().parking().occupied());
        assertEquals(8, result.hubs().getFirst().parking().usable());
        assertEquals(0, result.hubs().getFirst().charging().occupied());
        assertEquals(4, result.hubs().getFirst().charging().usable());
        assertEquals(0, BigDecimal.ZERO.compareTo(result.hubs().getFirst().powerKw()));

        var hub4Charging = monitoring.overview(4L).hubs().getFirst().charging();
        assertEquals(0, hub4Charging.occupied());
        assertEquals(3, hub4Charging.usable());
        assertEquals(0, BigDecimal.ZERO.compareTo(hub4Charging.percent()));

        db.jdbc.update("update charging_points set status='OutOfService' where hub_id=4");
        var hub4NoUsable = monitoring.overview(4L).hubs().getFirst().charging();
        assertNull(hub4NoUsable.percent());
        assertEquals("NO_USABLE_CAPACITY", hub4NoUsable.reason());
    }

    @Test
    void alertsDoNotDuplicateOrResolveOnStaleData() {
        var initial = monitoring.overview(1L).hubs().getFirst().parking();
        assertEquals(5, initial.occupied());
        assertEquals(8, initial.usable());
        alerts.evaluate();
        assertEquals(
                0,
                db.count(
                        "select count(*) from operational_alerts where hub_id=1 and resource_category='PARKING'"
                                + " and status='OPEN'"));

        // Occupy 2 additional spaces at HUB-A (7/8 = 87.5% >= 85%) using real vehicles to avoid INCONSISTENT_DATA
        new TransactionTemplate(manager)
                .executeWithoutResult(tx -> {
                    var now = OffsetDateTime.now(clock);
                    db.jdbc.update("update parking_spaces set status='Available',last_updated_at=? where id in (10,11)", now);
                    db.jdbc.update("update vehicles set current_hub_id=1,current_parking_space_id=6 where id=5");
                    db.jdbc.update("update vehicles set current_hub_id=1,current_parking_space_id=7 where id=6");
                    db.jdbc.update("update parking_spaces set status='Occupied',last_updated_at=? where id in (6,7)", now);
                });

        alerts.evaluate();
        alerts.evaluate();
        assertEquals(
                1,
                db.count(
                        "select count(*) from operational_alerts where hub_id=1 and resource_category='PARKING'"
                                + " and status='OPEN'"));
        db.jdbc.update(
                "update parking_spaces set last_updated_at=? where hub_id=1",
                OffsetDateTime.now(clock).minusHours(1));
        alerts.evaluate();
        assertEquals(
                1, db.count("select count(*) from operational_alerts where hub_id=1 and status='OPEN'"));
        assertNull(monitoring.overview(1L).hubs().getFirst().parking().percent());
        new TransactionTemplate(manager)
                .executeWithoutResult(tx -> {
                    var now = OffsetDateTime.now(clock);
                    db.jdbc.update(
                            "update parking_spaces set status='Available',last_updated_at=? where id=1",
                            now);
                    db.jdbc.update(
                            "update vehicles set current_hub_id=4,current_parking_space_id=24 where id=2");
                    db.jdbc.update(
                            "update parking_spaces set status='Occupied',last_updated_at=? where id=24",
                            now);
                    db.jdbc.update("update parking_spaces set last_updated_at=? where hub_id=1", now);
                });
        alerts.evaluate();
        assertEquals(
                0, db.count("select count(*) from operational_alerts where hub_id=1 and status='OPEN'"));
    }

    @Test
    void dispatchIsAtomicIdempotentAndChecksVersions() {
        var request = dispatchRequest("dispatch-1");
        Object first = dispatch.create(operator, request);
        Object repeated = dispatch.create(operator, request);
        assertEquals(json.canonical(first), json.canonical(repeated));
        assertEquals(1, db.count("select count(*) from dispatch_orders"));
        assertEquals(4, id(db.row("select * from vehicles where id=2"), "current_hub_id"));
        assertEquals(2, id(db.row("select id from vehicles where current_parking_space_id=24"), "id"));
        assertThrows(
                BusinessException.class,
                () -> dispatch.create(
                        operator,
                        new DispatchRequest(
                                "new",
                                1L,
                                4L,
                                request.vehicleIds(),
                                request.targetSpaceIds(),
                                request.versions(),
                                "stale")));
        assertEquals(1, db.count("select count(*) from processed_commands"));
    }

    @Test
    void lateDatabaseFailureRollsBackOrderItemsAllocationsAndAudit() {
        db.jdbc.execute(
                "create function reject_dispatch_audit() returns trigger language plpgsql as $$ begin if"
                        + " new.action_type='DISPATCH' then raise exception 'test audit failure'; end if;"
                        + " return new; end $$");
        db.jdbc.execute(
                "create trigger fail_dispatch before insert on audit_logs for each row execute function"
                        + " reject_dispatch_audit()");
        assertThrows(
                org.springframework.dao.DataAccessException.class,
                () -> dispatch.create(operator, dispatchRequest("rollback")));
        assertEquals(0, db.count("select count(*) from dispatch_orders"));
        assertEquals(0, db.count("select count(*) from dispatch_order_items"));
        assertEquals(0, db.count("select count(*) from processed_commands"));
        assertEquals(1, id(db.row("select * from vehicles where id=2"), "current_hub_id"));
        assertEquals(
                0, db.count("select count(*) from resource_allocations where source_use_case='UC18'"));
    }

    @Test
    void concurrentCommandsMoveVehicleOnlyOnce() throws Exception {
        var request = dispatchRequest("one-key");
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var tasks = List.<Callable<Object>>of(
                    () -> {
                        barrier.await();
                        return dispatch.create(operator, request);
                    },
                    () -> {
                        barrier.await();
                        return dispatch.create(operator, request);
                    });
            var outcomes = pool.invokeAll(tasks);
            assertEquals(json.canonical(outcomes.get(0).get()), json.canonical(outcomes.get(1).get()));
        }
        assertEquals(1, db.count("select count(*) from dispatch_orders"));
    }

    @Test
    void postgresRejectsOverlappingAllocationsButAllowsAdjacency() {
        var tx = new TransactionTemplate(manager);
        var start = OffsetDateTime.now(clock).plusHours(1);
        tx.executeWithoutResult(x -> allocation.allocate(
                ref("PARKING_SPACE", 10), 2, "TEST", null, start, start.plusHours(1), null));
        assertThrows(
                BusinessException.class,
                () -> tx.executeWithoutResult(x -> allocation.allocate(
                        ref("PARKING_SPACE", 10),
                        2,
                        "TEST",
                        null,
                        start.plusMinutes(1),
                        start.plusHours(2),
                        null)));
        tx.executeWithoutResult(x -> allocation.allocate(
                ref("PARKING_SPACE", 10),
                2,
                "TEST",
                null,
                start.plusHours(1),
                start.plusHours(2),
                null));
        assertEquals(
                2, db.count("select count(*) from resource_allocations where source_use_case='TEST'"));
    }

    record SessionHandle(long sessionId, long pointId, long vehicleId) {}

    long createQueuedSession(long hubId, long vehicleId, BigDecimal urgency) {
        var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var vehicle = db.row("select owner_user_id, battery_level from vehicles where id=?", vehicleId);
        return db.jdbc.queryForObject(
                "insert into charging_sessions(code,vehicle_id,user_id,hub_id,request_source,status,battery_at_request,urgency_factor,queued_at)"
                        + " values (?,?,?,?,'AUTO_POST_RETURN','Queued',?,?,?) returning id",
                Long.class,
                "CS-" + UUID.randomUUID().toString().substring(0, 18),
                vehicleId,
                vehicle.get("owner_user_id"),
                hubId,
                vehicle.get("battery_level"),
                urgency,
                now);
    }

    SessionHandle activeSession() {
        return activeSessionForVehicle(1L, 8L);
    }

    SessionHandle activeSessionForVehicle(long hubId, long vehicleId) {
        long sid = createQueuedSession(hubId, vehicleId, new BigDecimal("0.40"));
        charging.recalculateQueue();
        charging.reconcile(sid);
        var s = db.row("select * from charging_sessions where id=?", sid);
        long pid = id(s, "charging_point_id");
        clock.advance(1);
        var p = db.row("select * from charging_points where id=?", pid);
        telemetry.process(
                2L,
                new TelemetryRequest(
                        UUID.randomUUID().toString(),
                        "CHARGING_POINT",
                        p.get("code").toString(),
                        "CABLE_CONNECTED",
                        OffsetDateTime.now(clock),
                        map("sessionId", sid)));
        charging.reconcile(sid);
        assertEquals("Active", db.row("select * from charging_sessions where id=?", sid).get("status"));
        return new SessionHandle(sid, pid, vehicleId);
    }

    ChargingOperationRequest operation(String key, long sid, String reason, boolean versions) {
        var s = db.row("select * from charging_sessions where id=?", sid);
        return new ChargingOperationRequest(
                key,
                id(s, "version"),
                reason,
                null,
                false,
                null,
                versions
                        ? List.of(
                                ref("VEHICLE", id(s, "vehicle_id")),
                                ref("CHARGING_POINT", id(s, "charging_point_id")))
                        : null);
    }

    @Test
    void chargingPauseResumeStopPreservesCableAndSession() {
        var active = activeSession();
        long sid = active.sessionId();
        long pid = active.pointId();
        charging.operate(operator, sid, "pause", operation("pause", sid, "reduce load", false));
        var p = db.row("select * from charging_points where id=?", pid);
        assertEquals("Occupied", p.get("status"));
        assertEquals(0, decimal(p, "current_power_kw").signum());
        assertEquals("Paused", db.row("select * from charging_sessions where id=?", sid).get("status"));
        charging.operate(operator, sid, "resume", operation("resume", sid, "continue", true));
        assertEquals("Active", db.row("select * from charging_sessions where id=?", sid).get("status"));
        var stop = operation("stop", sid, "operator stop", false);
        charging.operate(operator, sid, "stop", stop);
        charging.operate(operator, sid, "stop", stop);
        assertEquals("Completed", db.row("select * from charging_sessions where id=?", sid).get("status"));
        assertEquals("Occupied", db.row("select * from charging_points where id=?", pid).get("status"));
        clock.advance(1);
        telemetry.process(
                2L,
                new TelemetryRequest(
                        "unplug",
                        "CHARGING_POINT",
                        p.get("code").toString(),
                        "CABLE_DISCONNECTED",
                        OffsetDateTime.now(clock),
                        Map.of()));
        assertEquals(
                "Available", db.row("select * from charging_points where id=?", pid).get("status"));
    }

    @Test
    void faultResolveKeepsInterruptedHistoryAndOccupiedPort() {
        var active = activeSession();
        long sid = active.sessionId();
        long pid = active.pointId();
        var reported = (Map<String, Object>) incidents.report(
                operator,
                new IncidentRequest(
                        "fault",
                        "CHARGING_POINT",
                        pid,
                        "TRANSIENT_POWER",
                        "CRITICAL",
                        "simulated fault"));
        long iid = ((Number) reported.get("id")).longValue();
        assertEquals(
                "InterruptedByFault", db.row("select * from charging_sessions where id=?", sid).get("status"));
        assertEquals(
                "OutOfService", db.row("select * from charging_points where id=?", pid).get("status"));
        assertThrows(
                BusinessException.class,
                () -> incidents.act(
                        operator,
                        iid,
                        "resolve",
                        new IncidentRequest.Action(
                                "resolve-early",
                                id(db.row("select * from incidents where id=?", iid), "version"),
                                "attempt",
                                null,
                                null)));
        incidents.act(
                operator,
                iid,
                "diagnose",
                new IncidentRequest.Action(
                        "diagnose",
                        id(db.row("select * from incidents where id=?", iid), "version"),
                        "reset",
                        null,
                        null));
        incidents.act(
                operator,
                iid,
                "resolve",
                new IncidentRequest.Action(
                        "resolve",
                        id(db.row("select * from incidents where id=?", iid), "version"),
                        "reset passed",
                        null,
                        null));
        assertEquals("Occupied", db.row("select * from charging_points where id=?", pid).get("status"));
        assertEquals(
                "InterruptedByFault", db.row("select * from charging_sessions where id=?", sid).get("status"));
    }

    @Test
    void telemetryDuplicateAndStaleDoNotOverwriteHold() {
        clock.advance(1);
        var event = new TelemetryRequest(
                "battery",
                "VEHICLE",
                "E-025",
                "BATTERY_UPDATE",
                OffsetDateTime.now(clock),
                map("batteryLevel", 31));
        telemetry.process(2L, event);
        var duplicate = (Map<String, Object>) telemetry.process(2L, event);
        assertEquals("IGNORED_DUPLICATE", duplicate.get("processingStatus"));
        telemetry.process(
                2L,
                new TelemetryRequest(
                        "old",
                        "VEHICLE",
                        "E-025",
                        "BATTERY_UPDATE",
                        OffsetDateTime.now(clock).minusMinutes(2),
                        map("batteryLevel", 1)));
        assertEquals(
                31,
                ((Number) db.row("select battery_level from vehicles where id=2").get("battery_level"))
                        .intValue());
        assertEquals(2, db.count("select count(*) from telemetry_events"));
    }

    @Test
    void delayedEventRechecksModeFlag() {
        telemetry.inject(
                operator, new DemoEventRequest("delayed", "VEHICLE_BREAKDOWN", "E-025", Map.of(), 5));
        db.jdbc.update("update system_configs set testing_demo_enabled=false where id=1");
        clock.advance(6);
        assertThrows(BusinessException.class, () -> telemetry.delayed("delayed"));
        assertEquals("Available", db.row("select * from vehicles where id=2").get("status"));
        assertEquals(0, db.count("select count(*) from telemetry_events"));
    }

    @Test
    void criticalSlaNotifiesOnlyOnce() {
        clock.advance(181);
        incidents.evaluateSla();
        incidents.evaluateSla();
        assertEquals(
                1, db.count("select count(*) from audit_logs where action_type='CRITICAL_SLA_EXCEEDED'"));
        assertNotNull(db.row("select sla_alerted_at from incidents where id=1").get("sla_alerted_at"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void simulationIsReproducibleAndLeavesOperationsUntouched() {
        String before = operationalState();
        var request = new SimulationRequest(
                "DEMAND_SURGE", map("targetHubId", 4, "demandSurgePercent", 60), 30, 42);
        var a = (Map<String, Object>) simulation.run(operator, request);
        var c = (Map<String, Object>) simulation.run(operator, request);
        assertEquals("COMPLETED", a.get("status"));
        assertEquals(json.canonical(a.get("result")), json.canonical(c.get("result")));
        assertEquals(before, operationalState());
        assertNotEquals(a.get("runId"), c.get("runId"));
    }

    String operationalState() {
        return json.canonical(
                map(
                        "vehicles",
                        db.rows("select * from vehicles order by id"),
                        "points",
                        db.rows("select * from charging_points order by id"),
                        "parking",
                        db.rows("select * from parking_spaces order by id"),
                        "allocations",
                        db.rows("select * from resource_allocations order by id"),
                        "alerts",
                        db.rows("select * from operational_alerts order by id"),
                        "audit",
                        db.rows("select * from audit_logs order by id")));
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> recommendation() {
        var run = (Map<String, Object>) simulation.run(
                operator,
                new SimulationRequest(
                        "DEMAND_SURGE", map("targetHubId", 3, "demandSurgePercent", 200), 30, 42));
        assertEquals("COMPLETED", run.get("status"));
        return ((List<Map<String, Object>>) run.get("recommendations"))
                .stream().filter(r -> r.get("type").equals("REDISTRIBUTION")).findFirst().orElseThrow();
    }

    ApplyRecommendationRequest applyRequest(String key, Map<String, Object> rec) {
        var payload = (Map<String, Object>) rec.get("actionPayload");
        return new ApplyRecommendationRequest(
                key,
                ((Number) rec.get("version")).longValue(),
                1L,
                List.of(json.read(json.write(payload.get("versions")), ResourceVersionRef[].class)));
    }

    @Test
    void concurrentApplyExecutesOnlyOneOperationalAction() throws Exception {
        var rec = recommendation();
        long id = ((Number) rec.get("id")).longValue();
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                barrier.await();
                return simulation.apply(operator, id, applyRequest("apply-1", rec));
            });
            var c = pool.submit(() -> {
                barrier.await();
                return simulation.apply(operator, id, applyRequest("apply-2", rec));
            });
            assertEquals(json.canonical(a.get()), json.canonical(c.get()));
        }
        assertEquals(1, db.count("select count(*) from dispatch_orders"));
        assertEquals(
                "APPLIED", db.row("select * from simulation_recommendations where id=?", id).get("status"));
    }

    @Test
    void staleRecommendationDoesNotWriteAppliedOrCommands() {
        var rec = recommendation();
        var request = applyRequest("stale-apply", rec);
        db.jdbc.update("update vehicles set resource_version=resource_version+1 where id=2");
        assertThrows(
                BusinessException.class,
                () -> simulation.apply(operator, ((Number) rec.get("id")).longValue(), request));
        assertEquals(0, db.count("select count(*) from dispatch_orders"));
        assertEquals(0, db.count("select count(*) from processed_commands"));
        assertEquals(
                "PENDING",
                db.row("select status from simulation_recommendations where id=?", rec.get("id"))
                        .get("status"));
    }

    @Test
    void realHttpSessionRoleAndCsrfEnforced() throws Exception {
        var anonymous = client();
        assertEquals(
                401, http(anonymous, "GET", "/api/v1/occ/monitoring/overview", null, null).statusCode());
        assertEquals(
                403,
                http(
                        anonymous,
                        "POST",
                        "/api/v1/auth/login",
                        map("email", "operator.demo@school.example", "password", "Demo@123"),
                        null)
                        .statusCode());
        login(anonymous, "student.demo@school.example");
        assertEquals(
                403, http(anonymous, "GET", "/api/v1/occ/monitoring/overview", null, null).statusCode());
        var op = client();
        login(op, "operator.demo@school.example");
        var overview = http(op, "GET", "/api/v1/occ/monitoring/overview", null, null);
        assertEquals(200, overview.statusCode(), overview.body());
        assertEquals(
                403, http(op, "POST", "/api/v1/occ/charging/recalculate", Map.of(), null).statusCode());
        db.jdbc.update("update users set status='Inactive' where id=2");
        assertEquals(401, http(op, "GET", "/api/v1/occ/monitoring/overview", null, null).statusCode());
        var admin = client();
        login(admin, "admin.demo@school.example");
        var adminStatus = http(
                admin,
                "POST",
                "/api/v1/demo/connections",
                new DemoConnectionRequest(
                        "admin-forbidden",
                        1L,
                        1L,
                        "CONNECT",
                        List.of(ref("VEHICLE", 2), ref("CHARGING_POINT", 1))),
                csrf(admin))
                .statusCode();
        assertEquals(403, adminStatus);
    }

    @Test
    void demoEndpointValidatesDtoBeforeControllerRoleCheck() throws Exception {
        var admin = client();
        login(admin, "admin.demo@school.example");
        // Filter-level RBAC denies non-Operator on /api/v1/demo/connections with 403 before MVC @Valid
        var response = http(
                admin,
                "POST",
                "/api/v1/demo/connections",
                map("vehicleId", 1, "chargingPointId", 1, "action", "CONNECT"),
                csrf(admin));
        assertEquals(403, response.statusCode(), response.body());

        var op = client();
        login(op, "operator.demo@school.example");
        var opInvalidDto = http(
                op,
                "POST",
                "/api/v1/demo/connections",
                map("vehicleId", 1, "chargingPointId", 1, "action", "CONNECT"),
                csrf(op));
        assertEquals(400, opInvalidDto.statusCode(), opInvalidDto.body());
    }

    @Test
    void futureScheduleAndCancelDoNotChangePhysicalPoint() {
        var owner = new Actor(4, "PrivateEVOwner", "Owner");
        var now = OffsetDateTime.now(clock);
        var result = (Map<String, Object>) charging.scheduleByOwner(
                owner,
                new ScheduleRequest(
                        "future",
                        12L,
                        3L,
                        8L,
                        now.plusHours(1),
                        now.plusHours(2),
                        List.of(ref("VEHICLE", 12), ref("CHARGING_POINT", 8))));
        long sid = ((Number) result.get("sessionId")).longValue();
        assertEquals("Scheduled", result.get("status"));
        assertEquals("Available", db.row("select * from charging_points where id=8").get("status"));
        assertNull(db.row("select * from vehicles where id=12").get("current_hub_id"));
        charging.cancel(owner, sid, operation("cancel", sid, "owner cancel", false));
        assertEquals("Available", db.row("select * from charging_points where id=8").get("status"));
        assertEquals(
                "Cancelled", db.row("select * from charging_sessions where id=?", sid).get("status"));
        assertEquals(
                0,
                db.count(
                        "select count(*) from resource_allocations where reference_id=? and status='ACTIVE'",
                        sid));
    }

    @Test
    void busyPointIsReplacedWithoutChangingConfirmedTimes() {
        long sid = createQueuedSession(1L, 2L, new BigDecimal("0.40"));
        charging.recalculateQueue();
        var old = db.row("select * from charging_sessions where id=?", sid);
        long oldPoint = id(old, "charging_point_id");
        db.jdbc.update("update charging_points set status='OutOfService' where id=?", oldPoint);
        charging.reconcile(sid);
        var fresh = db.row("select * from charging_sessions where id=?", sid);
        assertNotEquals(oldPoint, id(fresh, "charging_point_id"));
        assertEquals(old.get("scheduled_start_time"), fresh.get("scheduled_start_time"));
        assertEquals(old.get("scheduled_end_time"), fresh.get("scheduled_end_time"));
        assertEquals(
                "OutOfService", db.row("select * from charging_points where id=?", oldPoint).get("status"));
    }

    @Test
    void noShowRequiresReadyPoint() {
        long s1 = createQueuedSession(1L, 2L, new BigDecimal("0.40"));
        long s2 = createQueuedSession(1L, 3L, new BigDecimal("0.40"));
        charging.recalculateQueue();
        charging.reconcile(s1);
        clock.advance(901);
        charging.reconcile(s1);
        assertEquals(
                "NO_SHOW", db.row("select * from charging_sessions where id=?", s1).get("termination_reason"));
        var other = db.row("select * from charging_sessions where id=?", s2);
        db.jdbc.update(
                "update charging_points set status='OutOfService',held_session_id=null,port_ready_at=null"
                        + " where id=?",
                other.get("charging_point_id"));
        clock.advance(1000);
        charging.reconcile(s2);
        assertEquals(
                "PORT_UNAVAILABLE",
                db.row("select * from charging_sessions where id=?", s2).get("termination_reason"));
    }

    @Test
    void overrideSurvivesRecalculationAndUnknownBatteryNeverStarts() {
        db.jdbc.update("update vehicles set battery_level=null where id=8");
        long s1 = createQueuedSession(1L, 2L, new BigDecimal("0.40"));
        long s2 = createQueuedSession(1L, 3L, new BigDecimal("0.40"));
        long s3 = createQueuedSession(1L, 8L, new BigDecimal("0.40"));
        var now = OffsetDateTime.now(clock);
        charging.operate(
                operator,
                s3,
                "override",
                new ChargingOperationRequest(
                        "override", 0L, "operator priority", 1, false, now.plusHours(1), null));
        charging.recalculateQueue();
        assertEquals("Scheduled", db.row("select * from charging_sessions where id=?", s1).get("status"));
        assertEquals("Scheduled", db.row("select * from charging_sessions where id=?", s2).get("status"));
        assertEquals("Queued", db.row("select * from charging_sessions where id=?", s3).get("status"));
        assertEquals(
                1,
                ((Number) db.row("select * from charging_sessions where id=?", s3).get("manual_override_rank"))
                        .intValue());
        assertNotNull(db.row("select * from charging_sessions where id=?", s3).get("override_expires_at"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void applyChargingRecommendationAndRepeatAreAtomic() {
        long sid = createQueuedSession(4L, 15L, new BigDecimal("0.40"));
        var run = (Map<String, Object>) simulation.run(
                operator, new SimulationRequest("DEMAND_SURGE", map("targetHubId", 4), 10, 42));
        var rec = ((List<Map<String, Object>>) run.get("recommendations"))
                .stream().filter(x -> x.get("type").equals("SMART_CHARGING")).findFirst().orElseThrow();
        long rid = ((Number) rec.get("id")).longValue();
        var request = applyRequest("smart", rec);
        Object first = simulation.apply(operator, rid, request);
        assertEquals(json.canonical(first), json.canonical(simulation.apply(operator, rid, request)));
        assertEquals("Scheduled", db.row("select * from charging_sessions where id=?", sid).get("status"));
        assertEquals(0, db.count("select count(*) from dispatch_orders"));
        assertEquals(
                1, db.count("select count(*) from audit_logs where action_type='APPLY_RECOMMENDATION'"));
    }

    @Test
    void applyFailureAfterMovesRollsBackWholeRecommendation() {
        var rec = recommendation();
        db.jdbc.execute(
                "create function reject_applied() returns trigger language plpgsql as $$ begin if"
                        + " new.status='APPLIED' then raise exception 'test applied write failure'; end if;"
                        + " return new; end $$");
        db.jdbc.execute(
                "create trigger fail_apply before update on simulation_recommendations for each row execute"
                        + " function reject_applied()");
        assertThrows(
                org.springframework.dao.DataAccessException.class,
                () -> simulation.apply(
                        operator, ((Number) rec.get("id")).longValue(), applyRequest("failed", rec)));
        assertEquals(0, db.count("select count(*) from dispatch_orders"));
        assertEquals(0, db.count("select count(*) from dispatch_order_items"));
        assertEquals(0, db.count("select count(*) from processed_commands"));
        assertEquals(1, id(db.row("select * from vehicles where id=2"), "current_hub_id"));
        assertEquals(
                "PENDING",
                db.row("select status from simulation_recommendations where id=?", rec.get("id"))
                        .get("status"));
    }

    @Test
    void failedSimulationDoesNotPublishOperationalEffects() {
        long emptyHubId = db.jdbc.queryForObject(
                "insert into hubs(code,name,location,parking_capacity,max_power_limit_kw,operational_status,last_telemetry_at)"
                        + " values('HUB-EMPTY','Empty Hub','Test Campus',4,60.00,'ACTIVE',?) returning id",
                Long.class,
                OffsetDateTime.now(clock));
        String before = operationalState();
        var run = (Map<String, Object>) simulation.run(
                operator, new SimulationRequest("CHARGER_FAILURE", map("targetHubId", emptyHubId), 5, 42));
        assertEquals("FAILED", run.get("status"));
        assertNotNull(run.get("failureReason"));
        assertEquals(before, operationalState());
        assertEquals(0, ((List<?>) run.get("recommendations")).size());
    }

    @Test
    void surgeUsesReservationGuardsAndExpiredHoldsReleaseCorrectly() {
        clock.advance(1);
        telemetry.inject(
                operator, new DemoEventRequest("surge", "SURGE_ARRIVAL", "HUB-A", map("count", 2), 0));
        assertEquals(2, db.count("select count(*) from reservations where status='Confirmed'"));
        assertEquals(
                2,
                db.count(
                        "select count(*) from vehicles where status='Reserved' and active_hold_id is not"
                                + " null"));
        assertEquals(
                0,
                db.count(
                        "select count(*) from reservations r join vehicles v on v.id=r.vehicle_id where"
                                + " r.status='Confirmed' and v.battery_level<25"));
    }

    @Test
    void simulationReferencesMissingHubAreRejected() {
        assertThrows(
                BusinessException.class,
                () -> simulation.run(
                        operator, new SimulationRequest("DEMAND_SURGE", map("targetHubId", 999), 5, 42)));
        assertEquals(1, db.count("select count(*) from simulation_runs"));
    }

    @Test
    void storedSnapshotCanBeReplayedAfterClockChanges() {
        var a = (Map<String, Object>) simulation.run(
                operator, new SimulationRequest("DEMAND_SURGE", map("targetHubId", 4), 10, 42));
        clock.advance(600);
        var replay = (Map<String, Object>) simulation.replay(operator, ((Number) a.get("runId")).longValue());
        assertEquals("COMPLETED", replay.get("status"));
        assertEquals(
                json.canonical(a.get("initialSnapshot")), json.canonical(replay.get("initialSnapshot")));
        assertEquals(json.canonical(a.get("result")), json.canonical(replay.get("result")));
    }

    @Test
    void httpCommandsTypedResponsesAndOpenApi() throws Exception {
        var c = client();
        login(c, "operator.demo@school.example");
        var response = http(c, "POST", "/api/v1/occ/dispatch-orders", dispatchRequest("http-dispatch"), csrf(c));
        assertEquals(201, response.statusCode(), response.body());
        assertEquals("COMPLETED", json.object(response.body()).get("status"));
        var run = http(
                c,
                "POST",
                "/api/v1/occ/simulations/runs",
                new SimulationRequest("DEMAND_SURGE", map("targetHubId", 4), 5, 42),
                csrf(c));
        assertEquals(201, run.statusCode(), run.body());
        assertEquals("COMPLETED", json.object(run.body()).get("status"));
        var docs = http(c, "GET", "/v3/api-docs", null, null);
        assertEquals(200, docs.statusCode(), docs.body());
        assertTrue(docs.body().contains("/api/v1/occ/monitoring/overview"));
        java.nio.file.Files.writeString(java.nio.file.Path.of("target/be02-openapi.json"), docs.body());
    }

    @Test
    void configChangeAndFailedRunBlockApply() {
        var rec = recommendation();
        db.jdbc.update("update system_configs set config_version=config_version+1 where id=1");
        assertThrows(
                BusinessException.class,
                () -> simulation.apply(
                        operator,
                        ((Number) rec.get("id")).longValue(),
                        applyRequest("config-change", rec)));
        assertEquals(0, db.count("select count(*) from dispatch_orders"));
        db.jdbc.update("update system_configs set config_version=1 where id=1");
        db.jdbc.update(
                "update simulation_runs set status='FAILED' where id=(select run_id from"
                        + " simulation_recommendations where id=?)",
                rec.get("id"));
        assertThrows(
                BusinessException.class,
                () -> simulation.apply(
                        operator, ((Number) rec.get("id")).longValue(), applyRequest("failed-run", rec)));
    }

    @Test
    void livePowerAndVersionGuardsPreventResumeAboveBudget() {
        var active = activeSession();
        long sid = active.sessionId();
        long pid = active.pointId();
        charging.operate(operator, sid, "pause", operation("pause-budget", sid, "test", false));
        db.jdbc.update("update hubs set max_power_limit_kw=5 where id=1");
        assertThrows(
                BusinessException.class,
                () -> charging.operate(operator, sid, "resume", operation("over-budget", sid, "test", true)),
                "[APP-DEFECT] ChargingService.start()/resume fails to enforce Hub max_power_limit_kw");
        assertEquals("Paused", db.row("select * from charging_sessions where id=?", sid).get("status"));
        assertEquals(
                0,
                decimal(db.row("select * from charging_points where id=?", pid), "current_power_kw")
                        .signum());
    }

    @Test
    void surgeCannotStealVehicleWhileDispatchCommits() throws Exception {
        var r = dispatchRequest("vs-demand");
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                barrier.await();
                try {
                    dispatch.create(operator, r);
                } catch (BusinessException allowed) {
                    assertTrue(
                            Set.of("VEHICLE_UNAVAILABLE", "VERSION_CONFLICT", "ALLOCATION_CONFLICT")
                                    .contains(allowed.code()));
                }
                return null;
            });
            var c = pool.submit(() -> {
                barrier.await();
                new TransactionTemplate(manager)
                        .executeWithoutResult(tx -> reservations.createDemoDemand(1, 100));
                return null;
            });
            a.get();
            c.get();
        }
        var v = db.row("select * from vehicles where id=2");
        assertTrue(v.get("status").equals("Reserved") || id(v, "current_hub_id") == 4);
        assertFalse(v.get("status").equals("Reserved") && id(v, "current_hub_id") == 4);
    }

    @Test
    void graceChangeDoesNotRetroactivelyMoveConnectionDeadline() {
        long sid = createQueuedSession(1L, 2L, new BigDecimal("0.40"));
        charging.recalculateQueue();
        charging.reconcile(sid);
        var before = db.row("select connection_deadline from charging_sessions where id=?", sid)
                .get("connection_deadline");
        assertNotNull(before);
        db.jdbc.update(
                "update system_configs set grace_period_minutes=60,config_version=config_version+1 where"
                        + " id=1");
        clock.advance(901);
        charging.reconcile(sid);
        assertEquals(
                "NO_SHOW", db.row("select * from charging_sessions where id=?", sid).get("termination_reason"));
        assertEquals(
                before, db.row("select * from charging_sessions where id=?", sid).get("connection_deadline"));
    }

    @Test
    void maximumDemoHorizonCompletesWithinFiveSeconds() throws Exception {
        long start = System.nanoTime();
        var run = (Map<String, Object>) simulation.run(
                operator, new SimulationRequest("DEMAND_SURGE", map("targetHubId", 4), 240, 42));
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        assertEquals("COMPLETED", run.get("status"));
        assertTrue(elapsed < 5000, "Duration ms: " + elapsed);
        java.nio.file.Files.writeString(
                java.nio.file.Path.of("target/be02-performance.json"),
                json.write(
                        map(
                                "durationMinutes",
                                240,
                                "seed",
                                42,
                                "hubs",
                                4,
                                "vehicles",
                                12,
                                "points",
                                8,
                                "elapsedMs",
                                elapsed,
                                "limitMs",
                                5000)));
    }

    @Test
    void demoRefreshPreservesStateAndHolds() {
        new TransactionTemplate(manager)
                .executeWithoutResult(tx -> reservations.createDemoDemand(1, 1));
        var held = db.row(
                "select id,active_hold_id,status from vehicles where status='Reserved' order by id"
                        + " limit 1");
        clock.advance(3600);
        telemetry.refresh(operator, "refresh");
        assertEquals(
                held, db.row("select id,active_hold_id,status from vehicles where id=?", held.get("id")));
        assertEquals("OutOfService", db.row("select * from vehicles where id=11").get("status"));
        assertNotNull(monitoring.overview(1L).hubs().getFirst().parking().percent());
    }

    @Test
    void demoCableControlsWorkThroughAuthenticatedHttp() throws Exception {
        long sid = createQueuedSession(1L, 8L, new BigDecimal("0.40"));
        charging.recalculateQueue();
        charging.reconcile(sid);
        clock.advance(1);
        var s = db.row("select * from charging_sessions where id=?", sid);
        long pid = id(s, "charging_point_id");
        var c = client();
        login(c, "operator.demo@school.example");
        var response = http(
                c,
                "POST",
                "/api/v1/demo/connections",
                new DemoConnectionRequest(
                        "connect-http",
                        sid,
                        pid,
                        "CONNECT",
                        List.of(ref("VEHICLE", 8), ref("CHARGING_POINT", pid))),
                csrf(c));
        assertEquals(200, response.statusCode(), response.body());
        assertEquals("Active", db.row("select status from charging_sessions where id=?", sid).get("status"));
        assertEquals(
                409,
                http(
                        c,
                        "POST",
                        "/api/v1/demo/connections",
                        new DemoConnectionRequest(
                                "unsafe-disconnect",
                                sid,
                                pid,
                                "DISCONNECT",
                                List.of(ref("VEHICLE", 8), ref("CHARGING_POINT", pid))),
                        csrf(c))
                        .statusCode(),
                "[APP-DEFECT] Active session leaves current_power_kw=0 (ChargingService.start():662) and DISCONNECT does not block Active session");
    }

    @Test
    void inconsistentReverseParkingReferenceIsNotReportedAsEmpty() {
        db.jdbc.update("update parking_spaces set status='Available' where id=4");
        var metric = monitoring.overview(1L).hubs().getFirst().parking();
        assertNull(metric.percent());
        assertEquals("INCONSISTENT_DATA", metric.reason());
    }

    @Test
    void db01V4UpgradePreservesExistingDataAndMigrationChecksums() throws Exception {
        // Consolidated Flyway baseline: legacy V3-V7 migrations were squashed into V1__init_schema.sql and V2__seed_demo_data.sql.
        String name = "db01_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        db.jdbc.execute("create database " + name);
        String url = embeddedPostgres().getJdbcUrl("postgres", name);
        var v1 = Flyway.configure().dataSource(url, "postgres", "").target("1").load();
        v1.migrate();
        try (var connection = java.sql.DriverManager.getConnection(url, "postgres", "");
                var statement = connection.createStatement()) {
            var colRes = statement.executeQuery(
                    "select count(*) from information_schema.columns where table_name='parking_spaces'"
                            + " and column_name='occupied_vehicle_id'");
            assertTrue(colRes.next());
            assertEquals(0, colRes.getInt(1));

            var all = Flyway.configure().dataSource(url, "postgres", "").load();
            all.migrate();
            all.validate();

            statement.executeUpdate(
                    "update users set full_name='preserved operator',password_hash='custom hash' where id=2");
            statement.executeUpdate(
                    "update vehicles set current_parking_space_id=24,current_hub_id=4 where id=2");
            statement.executeUpdate("update parking_spaces set status='Available' where id=1");
            statement.executeUpdate("update parking_spaces set status='Occupied' where id=24");

            assertEquals(0, all.migrate().migrationsExecuted);
            all.validate();

            var result = statement.executeQuery("select full_name,password_hash from users where id=2");
            assertTrue(result.next());
            assertEquals("preserved operator", result.getString(1));
            assertEquals("custom hash", result.getString(2));
            result = statement.executeQuery("select current_parking_space_id from vehicles where id=2");
            assertTrue(result.next());
            assertEquals(24, result.getLong(1));
            assertEquals("2", all.info().current().getVersion().getVersion());
        }
    }

    @Test
    void db01AuditAndBe02CommandUseTheSameIdempotencyRecord() {
        var request = dispatchRequest("shared-command");
        var outcome = (Map<String, Object>) dispatch.create(operator, request);
        var found = audits.findIdempotentResult(2L, "DISPATCH", "shared-command", request, Map.class);
        assertTrue(found.isPresent());
        assertEquals(outcome.get("code"), found.get().get("code"));
        assertEquals(1, db.count("select count(*) from processed_commands"));
        assertEquals(
                0,
                db.count(
                        "select count(*) from information_schema.columns where table_name='processed_commands'"
                                + " and column_name='actor_id'"));
        assertThrows(
                BusinessException.class,
                () -> audits.findIdempotentResult(
                        2L, "DISPATCH", "shared-command", map("different", true), Map.class));
    }

    @Test
    void db01AuditApiRedactsSecretsAndKeepsChargingSessionIds() {
        new TransactionTemplate(manager)
                .executeWithoutResult(tx -> {
                    var user = entities.find(com.room209.semh.domain.entity.User.class, 2L);
                    var log = audits.recordAudit(
                            user,
                            "UC29",
                            "DB01_AUDIT",
                            "VEHICLE",
                            "2",
                            "review",
                            map("password", "secret-before", "sessionId", "secret-cookie"),
                            map("nested", map("token", "secret-token"), "sessionId", 123));
                    assertNotNull(log.getId());
                    audits.saveIdempotentResult(
                            user, "DB01_DEMO", "audit-cmd", map("input", 1), 200, map("ok", true));
                    assertTrue(
                            audits
                                    .findIdempotentResult(2L, "DB01_DEMO", "audit-cmd", map("input", 1), Map.class)
                                    .isPresent());
                });
        var row = db.row(
                "select old_value_json,new_value_json from audit_logs where action_type='DB01_AUDIT'");
        assertFalse(row.toString().contains("secret-"));
        assertTrue(row.toString().contains("[REDACTED]"));
        assertEquals(
                123, ((Number) json.object(row.get("new_value_json")).get("sessionId")).intValue());
    }

    @Test
    void db01TypedAllocationUsesBe02LocksVersionsAndOwnerProtection() {
        long aid = new TransactionTemplate(manager)
                .execute(tx -> {
                    var owner = entities.find(com.room209.semh.domain.entity.User.class, 3L);
                    var version = ref("VEHICLE", 2);
                    var managedVehicle = entities.find(com.room209.semh.domain.entity.Vehicle.class, 2L);
                    var result = allocation.checkAndAllocate(
                            new ResourceAllocationService.AllocationCommand(
                                    com.room209.semh.common.enums.AllocatableResourceType.VEHICLE,
                                    2L,
                                    owner,
                                    com.room209.semh.common.enums.AllocationMode.IMMEDIATE,
                                    "UC06",
                                    OffsetDateTime.now(clock),
                                    OffsetDateTime.now(clock).plusMinutes(10),
                                    version.expectedResourceVersion(),
                                    version.expectedAllocationVersion(),
                                    null));
                    assertNotNull(result.allocation().getId());
                    assertEquals(
                            com.room209.semh.common.enums.VehicleStatus.Reserved, managedVehicle.getStatus());
                    assertTrue(result.newResourceVersion() > version.expectedResourceVersion());
                    return result.allocation().getId();
                });
        assertEquals("Reserved", db.row("select * from vehicles where id=2").get("status"));
        assertThrows(
                BusinessException.class,
                () -> new TransactionTemplate(manager)
                        .executeWithoutResult(tx -> allocation.releaseAllocation(
                                aid, 4L, com.room209.semh.common.enums.AllocationStatus.RELEASED)));
        new TransactionTemplate(manager)
                .executeWithoutResult(tx -> {
                    allocation.releaseAllocation(
                            aid, 3L, com.room209.semh.common.enums.AllocationStatus.RELEASED);
                    allocation.releaseAllocation(
                            aid, 3L, com.room209.semh.common.enums.AllocationStatus.RELEASED);
                });
        assertEquals("Available", db.row("select * from vehicles where id=2").get("status"));
        assertNull(db.row("select * from vehicles where id=2").get("active_hold_id"));
    }

    @Test
    void db01FutureAllocationDoesNotSeizePhysicalParkingSpace() {
        new TransactionTemplate(manager)
                .executeWithoutResult(tx -> {
                    var version = ref("PARKING_SPACE", 4);
                    var user = entities.find(com.room209.semh.domain.entity.User.class, 4L);
                    allocation.checkAndAllocate(
                            new ResourceAllocationService.AllocationCommand(
                                    com.room209.semh.common.enums.AllocatableResourceType.PARKING_SPACE,
                                    4L,
                                    user,
                                    com.room209.semh.common.enums.AllocationMode.FUTURE,
                                    "UC13",
                                    OffsetDateTime.now(clock).plusHours(1),
                                    OffsetDateTime.now(clock).plusHours(2),
                                    version.expectedResourceVersion(),
                                    version.expectedAllocationVersion(),
                                    null));
                });
        assertEquals("Occupied", db.row("select * from parking_spaces where id=4").get("status"));
        assertEquals(4, id(db.row("select * from vehicles where id=8"), "current_parking_space_id"));
    }

    @Test
    void db01TypedTelemetryPreservesSourceHoldAndIdempotency() {
        var before = db.row("select * from vehicles where id=1");
        clock.advance(1);
        var event = new TelemetryRequest(
                "iot-measurement",
                com.room209.semh.common.enums.TelemetryDeviceType.VEHICLE,
                before.get("code").toString(),
                "BATTERY_REPORTED",
                com.room209.semh.common.enums.TelemetrySource.IOT,
                OffsetDateTime.now(clock),
                30,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        var result = telemetry.processEvent(event);
        assertEquals("APPLIED", result.processingStatus().name());
        assertEquals("IOT", result.source());
        assertEquals(
                "IOT",
                db.row("select * from telemetry_events where event_id='iot-measurement'").get("source"));
        assertEquals("IGNORED_DUPLICATE", telemetry.processEvent(event).processingStatus().name());
        assertEquals(
                1, db.count("select count(*) from telemetry_events where event_id='iot-measurement'"));
        assertEquals(
                before.get("active_hold_id"),
                db.row("select * from vehicles where id=1").get("active_hold_id"));
    }

    @Test
    void db01FaultTelemetryRunsIncidentAndChargingLifecycleTogether() {
        var active = activeSession();
        long sid = active.sessionId();
        long point = active.pointId();
        clock.advance(1);
        var code = db.row("select code from charging_points where id=?", point).get("code").toString();
        var event = new TelemetryRequest(
                "iot-point-fault",
                com.room209.semh.common.enums.TelemetryDeviceType.CHARGING_POINT,
                code,
                "CONNECTOR_FAULT",
                com.room209.semh.common.enums.TelemetrySource.IOT,
                OffsetDateTime.now(clock),
                null,
                null,
                BigDecimal.ZERO,
                null,
                null,
                "CP_HARDWARE",
                "sensor fault",
                null);
        assertEquals("APPLIED", telemetry.processEvent(event).processingStatus().name());
        assertEquals(
                "InterruptedByFault", db.row("select * from charging_sessions where id=?", sid).get("status"));
        assertEquals(
                0,
                db.count(
                        "select count(*) from resource_allocations where reference_id=? and"
                                + " source_use_case='UC20' and status='ACTIVE'",
                        sid));
        assertEquals(
                "OutOfService", db.row("select * from charging_points where id=?", point).get("status"));
    }

    @Test
    void reachingFullBatteryEndsSameSessionAndPreservesCable() {
        var active = activeSession();
        long sid = active.sessionId();
        long point = active.pointId();
        clock.advance(1);
        var session = db.row("select * from charging_sessions where id=?", sid);
        var vehicle = db.row("select * from vehicles where id=?", session.get("vehicle_id"));
        telemetry.processEvent(
                new TelemetryRequest(
                        "fully-charged",
                        com.room209.semh.common.enums.TelemetryDeviceType.VEHICLE,
                        vehicle.get("code").toString(),
                        "BATTERY_UPDATE",
                        com.room209.semh.common.enums.TelemetrySource.IOT,
                        OffsetDateTime.now(clock),
                        100,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null));
        charging.reconcile(sid);
        assertEquals("Completed", db.row("select * from charging_sessions where id=?", sid).get("status"));
        assertEquals(
                "BATTERY_TARGET_REACHED",
                db.row("select * from charging_sessions where id=?", sid).get("termination_reason"));
        var port = db.row("select * from charging_points where id=?", point);
        assertEquals("Occupied", port.get("status"));
        assertEquals(Boolean.TRUE, port.get("cable_connected"));
        assertEquals(0, decimal(port, "current_power_kw").signum());
    }

    @Test
    void firstIotMeasurementVerifiesNewVehicleButDoesNotHealAnIncident() {
        db.jdbc.update(
                "update vehicles set"
                        + " readiness='NOT_VERIFIED',status='OutOfService',status_reason='NOT_VERIFIED' where"
                        + " id=2");
        clock.advance(1);
        telemetry.processEvent(
                new TelemetryRequest(
                        "initial-measurement",
                        com.room209.semh.common.enums.TelemetryDeviceType.VEHICLE,
                        "E-025",
                        "MEASUREMENT",
                        com.room209.semh.common.enums.TelemetrySource.IOT,
                        OffsetDateTime.now(clock),
                        52,
                        false,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null));
        assertEquals("VERIFIED", db.row("select * from vehicles where id=2").get("readiness"));
        assertEquals("Available", db.row("select * from vehicles where id=2").get("status"));
        clock.advance(1);
        telemetry.processEvent(
                new TelemetryRequest(
                        "hardware-fault",
                        com.room209.semh.common.enums.TelemetryDeviceType.VEHICLE,
                        "E-025",
                        "HARDWARE_FAULT",
                        com.room209.semh.common.enums.TelemetrySource.IOT,
                        OffsetDateTime.now(clock),
                        null,
                        null,
                        null,
                        null,
                        null,
                        "HARDWARE",
                        "fault",
                        null));
        clock.advance(1);
        telemetry.processEvent(
                new TelemetryRequest(
                        "post-fault-measurement",
                        com.room209.semh.common.enums.TelemetryDeviceType.VEHICLE,
                        "E-025",
                        "MEASUREMENT",
                        com.room209.semh.common.enums.TelemetrySource.IOT,
                        OffsetDateTime.now(clock),
                        90,
                        false,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null));
        assertEquals("OutOfService", db.row("select * from vehicles where id=2").get("status"));
    }

    @Test
    void faultDuringActiveTripUsesTripHubWithoutRewritingLocationOrTrip() {
        var now = OffsetDateTime.now(clock);
        long aid = db.jdbc.queryForObject(
                "insert into"
                        + " resource_allocations(hold_id,resource_type,resource_id,owner_user_id,allocation_mode,source_use_case,start_time,end_time,status)"
                        + " values('HOLD-TR-FAULT','VEHICLE',2,3,'IMMEDIATE','UC08',?,?,'CONSUMED')"
                        + " returning id",
                Long.class,
                now.minusMinutes(5),
                now.plusMinutes(5));
        long reservation = db.jdbc.queryForObject(
                "insert into"
                        + " reservations(code,user_id,hub_id,vehicle_id,allocation_id,reservation_type,status,start_time,end_time,expires_at)"
                        + " values('RV-FAULT-TRIP',3,1,2,?,'VEHICLE_DIRECT_PICKUP','Active',?,?,?) returning"
                        + " id",
                Long.class,
                aid,
                now.minusMinutes(5),
                now.plusMinutes(5),
                now.plusMinutes(5));
        db.jdbc.update(
                "insert into trips(code,user_id,vehicle_id,reservation_id,start_hub_id,start_battery_level)"
                        + " values('TR-FAULT-TRIP',3,2,?,1,52)",
                reservation);
        db.jdbc.update(
                "update vehicles set status='InUse',current_hub_id=null,current_parking_space_id=null where"
                        + " id=2");
        db.jdbc.update("update parking_spaces set status='Available' where id=4");
        clock.advance(1);
        telemetry.processEvent(
                new TelemetryRequest(
                        "inuse-fault",
                        com.room209.semh.common.enums.TelemetryDeviceType.VEHICLE,
                        "E-025",
                        "HARDWARE_FAULT",
                        com.room209.semh.common.enums.TelemetrySource.IOT,
                        OffsetDateTime.now(clock),
                        null,
                        null,
                        null,
                        null,
                        null,
                        "HARDWARE",
                        "fault",
                        null));
        var vehicle = db.row("select * from vehicles where id=2");
        assertEquals("OutOfService", vehicle.get("status"));
        assertNull(vehicle.get("current_hub_id"));
        assertNull(vehicle.get("current_parking_space_id"));
        assertEquals("Active", db.row("select * from trips where code='TR-FAULT-TRIP'").get("status"));
        assertEquals(
                1,
                id(
                        db.row("select * from incidents where vehicle_id=2 and error_code='HARDWARE'"),
                        "hub_id"));
    }

    @Test
    void db01MetricAdaptersRespectTheSameFreshnessAsMonitoring() {
        db.jdbc.update(
                "update charging_points set last_telemetry_at=? where hub_id=1",
                OffsetDateTime.now(clock).minusHours(1));
        new TransactionTemplate(manager)
                .executeWithoutResult(tx -> {
                    var hub = entities.find(com.room209.semh.domain.entity.Hub.class, 1L);
                    var points = entities
                            .createQuery(
                                    "from ChargingPoint p where p.hub.id=1",
                                    com.room209.semh.domain.entity.ChargingPoint.class)
                            .getResultList();
                    var policy = new com.room209.semh.domain.policy.MetricsPolicy(clock, Duration.ofMinutes(10));
                    var result = policy.evaluateChargingMetrics(hub, points, 85);
                    assertFalse(result.valid());
                    assertEquals("STALE_DATA", result.invalidReason());
                });
        assertNull(monitoring.overview(1L).hubs().getFirst().charging().percent());
    }

    @Test
    void legacyDemoDelayUsesDurableJobsAndRechecksAtExecution() {
        var request = new DemoEventRequest(
                "legacy-delayed",
                "VEHICLE_FAULT",
                "HUB-A",
                "E-025",
                5,
                null,
                null,
                null,
                "LEGACY_FAULT",
                "fault");
        telemetry.inject(operator, request);
        assertEquals(
                "SCHEDULED",
                telemetry.status("legacy-delayed") instanceof Map<?, ?> m ? m.get("status") : null);
        assertEquals("Available", db.row("select * from vehicles where id=2").get("status"));
        clock.advance(6);
        telemetry.delayed("legacy-delayed");
        assertEquals("OutOfService", db.row("select * from vehicles where id=2").get("status"));
        assertEquals("COMPLETED", ((Map<?, ?>) telemetry.status("legacy-delayed")).get("status"));
        assertEquals(
                1, db.count("select count(*) from telemetry_events where event_id='legacy-delayed'"));
    }

    @Test
    void db01HubTelemetryReturnsVersionWithoutChangingConfiguredPowerLimit() {
        clock.advance(1);
        var before = decimal(db.row("select * from hubs where id=1"), "max_power_limit_kw");
        var response = telemetry.processEvent(
                new TelemetryRequest(
                        "hub-iot",
                        com.room209.semh.common.enums.TelemetryDeviceType.HUB,
                        "HUB-A",
                        "STATE_REPORT",
                        com.room209.semh.common.enums.TelemetrySource.IOT,
                        OffsetDateTime.now(clock),
                        null,
                        null,
                        null,
                        new BigDecimal("999"),
                        null,
                        null,
                        null,
                        null));
        assertEquals(
                com.room209.semh.common.enums.TelemetryProcessingStatus.APPLIED,
                response.processingStatus());
        assertNotNull(response.resourceVersion());
        assertEquals(before, decimal(db.row("select * from hubs where id=1"), "max_power_limit_kw"));
    }

    @Test
    void privateVehicleDisallowsMultipleConcurrentChargingSchedules() {
        var active = activeSession();
        long sid = active.sessionId();
        long point = active.pointId();
        var current = db.row("select * from charging_sessions where id=?", sid);
        long vehicle = id(current, "vehicle_id");
        db.jdbc.update(
                "update vehicles set ownership_type='PRIVATE',owner_user_id=4 where id=?", vehicle);
        db.jdbc.update("update charging_sessions set user_id=4 where id=?", sid);
        var owner = new Actor(4, "PrivateEVOwner", "owner");
        var start = time(current.get("scheduled_end_time")).plusHours(1);

        // Attempting to schedule while another session is Active must be rejected
        var ex = assertThrows(
                BusinessException.class,
                () -> charging.scheduleByOwner(
                        owner,
                        new ScheduleRequest(
                                "future-while-active",
                                vehicle,
                                1L,
                                point,
                                start,
                                start.plusMinutes(30),
                                List.of(ref("VEHICLE", vehicle), ref("CHARGING_POINT", point)))));
        assertEquals("ALREADY_SCHEDULED", ex.code());

        // Once the session is Completed, the owner is allowed to schedule again
        db.jdbc.update("update charging_sessions set status='Completed' where id=?", sid);
        var result = (Map<String, Object>) charging.scheduleByOwner(
                owner,
                new ScheduleRequest(
                        "future-after-completed",
                        vehicle,
                        1L,
                        point,
                        start,
                        start.plusMinutes(30),
                        List.of(ref("VEHICLE", vehicle), ref("CHARGING_POINT", point))));
        assertEquals("Scheduled", result.get("status"));
        assertNotNull(
                db.row("select allocation_id from charging_sessions where id=?", result.get("sessionId"))
                        .get("allocation_id"));
    }

  @Test
  void reorderQueueUpdatesPriorityAndRanks() {
    var op = new Actor(2, "Operator", "Operator");
    db.jdbc.update("delete from charging_sessions where id in (101, 102)");
    db.jdbc.update("insert into charging_sessions(id, code, vehicle_id, user_id, hub_id, request_source, status, priority_score, queued_at) values (101, 'CS-TEST-101', 1, 1, 1, 'MANUAL_STUDENT', 'Queued', 10.0, now()), (102, 'CS-TEST-102', 2, 1, 1, 'MANUAL_STUDENT', 'Queued', 20.0, now())");
    var reordered = (List<?>) charging.reorderQueue(op, 1L, List.of(102L, 101L));
    assertEquals(2, reordered.size());
    var s102 = db.row("select manual_override_rank, is_emergency_override from charging_sessions where id=102");
    var s101 = db.row("select manual_override_rank, is_emergency_override from charging_sessions where id=101");
    assertEquals(1, ((Number) s102.get("manual_override_rank")).intValue());
    assertEquals(2, ((Number) s101.get("manual_override_rank")).intValue());
    assertTrue((Boolean) s102.get("is_emergency_override"));
    assertTrue((Boolean) s101.get("is_emergency_override"));
    db.jdbc.update("delete from charging_sessions where id in (101, 102)");
  }

  @Test
  void recommissionVehicleAndChargingPointViaAdminApi() throws Exception {
    var admin = client();
    login(admin, "admin.demo@school.example");

    var row = db.row("select resource_version, allocation_version from vehicles where id=1");
    var resVer = ((Number) row.get("resource_version")).longValue();
    var allocVer = ((Number) row.get("allocation_version")).longValue();

    var failResp = http(
        admin,
        "POST",
        "/api/v1/admin/vehicles/1/recommission",
        map("commandId", "cmd-rec-fail", "expectedResourceVersion", resVer, "expectedAllocationVersion", allocVer, "reason", "Test active"),
        csrf(admin));
    assertEquals(409, failResp.statusCode());

    db.jdbc.update("update vehicles set readiness='DECOMMISSIONED', status='OutOfService' where id=1");

    var okResp = http(
        admin,
        "POST",
        "/api/v1/admin/vehicles/1/recommission",
        map("commandId", "cmd-rec-ok", "expectedResourceVersion", resVer, "expectedAllocationVersion", allocVer, "reason", "Khôi phục xe"),
        csrf(admin));
    assertEquals(200, okResp.statusCode());

    var updated = db.row("select readiness, status from vehicles where id=1");
    assertEquals("VERIFIED", updated.get("readiness"));
    assertEquals("Available", updated.get("status"));
  }

  @Test
  void registerPrivateVehicleViaCatalogApi() throws Exception {
    var owner = client();
    login(owner, "pev.demo@school.example");

    var typesResp = http(owner, "GET", "/api/v1/catalog/vehicle-types", null, null);
    assertEquals(200, typesResp.statusCode());

    var regResp = http(
        owner,
        "POST",
        "/api/v1/catalog/my-vehicles",
        map("code", "PEV-TEST-01", "licensePlate", "59X3-999.99", "vehicleTypeId", 2, "initialBatteryLevel", 95),
        csrf(owner));
    assertEquals(201, regResp.statusCode());

    var dupCodeResp = http(
        owner,
        "POST",
        "/api/v1/catalog/my-vehicles",
        map("code", "PEV-TEST-01", "licensePlate", "59X3-888.88", "vehicleTypeId", 2, "initialBatteryLevel", 95),
        csrf(owner));
    assertEquals(409, dupCodeResp.statusCode());

    var dupPlateResp = http(
        owner,
        "POST",
        "/api/v1/catalog/my-vehicles",
        map("code", "PEV-TEST-02", "licensePlate", "59X3-999.99", "vehicleTypeId", 2, "initialBatteryLevel", 95),
        csrf(owner));
    assertEquals(409, dupPlateResp.statusCode());

    var myVehiclesResp = http(owner, "GET", "/api/v1/catalog/my-vehicles", null, null);
    assertEquals(200, myVehiclesResp.statusCode());
    assertTrue(myVehiclesResp.body().contains("PEV-TEST-01"));
    assertTrue(myVehiclesResp.body().contains("59X3-999.99"));
  }
}
