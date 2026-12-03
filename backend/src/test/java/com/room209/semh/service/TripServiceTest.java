package com.room209.semh.service;

import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.integration.PostgresIntegrationTestSupport;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Integration tests for UC08 (Pickup), UC09 (Return & Assisted Return), AutoChargingListener
 * post-commit isolation, and UC12 (Trip & Reservation History).
 *
 * <p>Spec conflicts observed against Acceptance Baseline (Option 3A):
 * <ul>
 *   <li>[SPEC-CONFLICT] Return low-battery threshold: ch3_behavior_ui.tex L14/L100, ch5_design_trace.tex L448,
 *       ch6_testing_demo.tex L35/L100, and ResourceEligibilityPolicy.java:18 use &lt; 80% for WaitingForCharge;
 *       ch2_requirements.tex UC09 (L1319/1322/1330) &amp; STATE_MODEL.md L40-41 specify &lt; 25%; ch5 L996 states
 *       &lt; 20%; BACKEND_DESIGN.md L134 states &lt;= 15%; USE_CASE_MECHANICS.md L229-233 states Available on return.
 *   <li>[SPEC-CONFLICT] Assisted return Admin role: BACKEND_DESIGN.md L87 forbids Admin from calling
 *       POST /api/v1/occ/trips/return, whereas SecurityConfig.java:43-44 and ch3 L45 / ch4 L160 allow
 *       both Operator and Admin on /api/v1/occ/**.
 * </ul>
 */
public class TripServiceTest extends PostgresIntegrationTestSupport {

  @Autowired private ApplicationEventPublisher events;

  private HttpClient loginAs(String email) throws Exception {
    var c = client();
    login(c, email);
    return c;
  }

  private HttpClient registerAndLogin(String email, String role, String studentCode) throws Exception {
    var c = client();
    var reg =
        http(
            c,
            "POST",
            "/api/v1/auth/register",
            Map.of(
                "email", email,
                "password", "Demo@123",
                "confirmPassword", "Demo@123",
                "fullName", "QA " + studentCode,
                "studentCode", studentCode,
                "role", role),
            csrf(c));
    assertEquals(201, reg.statusCode(), reg.body());
    login(c, email, "Demo@123");
    return c;
  }

  private HttpResponse<String> post(HttpClient c, String path, Object body) throws Exception {
    return http(c, "POST", path, body, csrf(c));
  }

  private HttpResponse<String> patch(HttpClient c, String path, Object body) throws Exception {
    return http(c, "PATCH", path, body, csrf(c));
  }

  private Map<String, Object> reserveVehicle(HttpClient c, long vehicleId) throws Exception {
    var r = ref("VEHICLE", vehicleId);
    var res =
        post(
            c,
            "/api/v1/reservations/vehicle",
            Map.of(
                "commandId", UUID.randomUUID().toString(),
                "vehicleId", vehicleId,
                "expectedResourceVersion", r.expectedResourceVersion(),
                "expectedAllocationVersion", r.expectedAllocationVersion()));
    assertEquals(201, res.statusCode(), res.body());
    return json.object(res.body());
  }

  private Map<String, Object> directPickup(HttpClient c, long vehicleId, String code) throws Exception {
    var r = ref("VEHICLE", vehicleId);
    var res =
        post(
            c,
            "/api/v1/trips/pickup",
            Map.of(
                "commandId", UUID.randomUUID().toString(),
                "vehicleCode", code,
                "expectedResourceVersion", r.expectedResourceVersion(),
                "expectedAllocationVersion", r.expectedAllocationVersion()));
    assertEquals(201, res.statusCode(), res.body());
    return json.object(res.body());
  }

  private Map<String, Object> holdParking(HttpClient c, long spaceId) throws Exception {
    var s = ref("PARKING_SPACE", spaceId);
    var res =
        post(
            c,
            "/api/v1/reservations/parking",
            Map.of(
                "commandId", UUID.randomUUID().toString(),
                "parkingSpaceId", spaceId,
                "expectedResourceVersion", s.expectedResourceVersion(),
                "expectedAllocationVersion", s.expectedAllocationVersion()));
    assertEquals(201, res.statusCode(), res.body());
    return json.object(res.body());
  }

  private Map<String, Object> returnBody(long tripId, long destHubId, long spaceId) {
    var t = db.row("select version, vehicle_id from trips where id=?", tripId);
    var v = ref("VEHICLE", ((Number) t.get("vehicle_id")).longValue());
    var p = ref("PARKING_SPACE", spaceId);
    return Map.of(
        "commandId", UUID.randomUUID().toString(),
        "tripId", tripId,
        "destinationHubId", destHubId,
        "parkingSpaceId", spaceId,
        "expectedTripVersion", t.get("version"),
        "expectedResourceVersion", v.expectedResourceVersion(),
        "expectedParkingVersion", p.expectedResourceVersion(),
        "expectedParkingAllocationVersion", p.expectedAllocationVersion());
  }

  @Test
  void pickupViaReservationTransitionsStatesConsumesAllocationAndEnforcesGuards() throws Exception {
    var student = loginAs("student.demo@school.example");
    var other = registerAndLogin("st-pick-" + UUID.randomUUID() + "@school.example", "Student", "2410881");

    var hold = reserveVehicle(student, 2L); // E-025 parked at P-A01 (id=1) in HUB-A (id=1)
    long rid = ((Number) hold.get("id")).longValue();
    var vehRef = ref("VEHICLE", 2L);

    // Other student cannot pick up someone else's reservation -> 403
    assertEquals(
        403,
        post(
                other,
                "/api/v1/trips/pickup",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "reservationId", rid,
                    "vehicleCode", "E-025",
                    "expectedReservationVersion", hold.get("version"),
                    "expectedResourceVersion", vehRef.expectedResourceVersion()))
            .statusCode());

    // Mismatched vehicleCode -> 409
    assertEquals(
        409,
        post(
                student,
                "/api/v1/trips/pickup",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "reservationId", rid,
                    "vehicleCode", "E-027",
                    "expectedReservationVersion", hold.get("version"),
                    "expectedResourceVersion", vehRef.expectedResourceVersion()))
            .statusCode());

    // Valid reservation pickup -> 201
    String cmd = UUID.randomUUID().toString();
    var pickupPayload =
        Map.of(
            "commandId", cmd,
            "reservationId", rid,
            "vehicleCode", "E-025",
            "expectedReservationVersion", hold.get("version"),
            "expectedResourceVersion", vehRef.expectedResourceVersion());
    var res = post(student, "/api/v1/trips/pickup", pickupPayload);
    assertEquals(201, res.statusCode(), res.body());
    var trip = json.object(res.body());
    long tripId = ((Number) trip.get("id")).longValue();
    assertEquals("Active", trip.get("status"));
    assertEquals(85, ((Number) trip.get("batteryLevel")).intValue());

    // Vehicle -> InUse & location cleared, source P-A01 -> Available, allocation -> CONSUMED, reservation -> Active
    var vRow = db.row("select * from vehicles where id=2");
    assertEquals("InUse", vRow.get("status"));
    assertNull(vRow.get("current_hub_id"));
    assertNull(vRow.get("current_parking_space_id"));
    assertNull(vRow.get("active_hold_id"));
    assertEquals("Available", db.row("select status from parking_spaces where id=1").get("status"));

    var alloc = db.row("select * from resource_allocations where reference_id=? and resource_type='VEHICLE'", rid);
    assertEquals("CONSUMED", alloc.get("status"));
    assertNotNull(alloc.get("released_at"));

    var rRow = db.row("select * from reservations where id=?", rid);
    assertEquals("Active", rRow.get("status"));
    assertNotNull(rRow.get("checked_in_at"));

    assertEquals(1, db.count("select count(*) from audit_logs where use_case_code='UC08' and action_type='PICKUP' and target_id=?", String.valueOf(tripId)));

    // Idempotent replay vs payload mismatch
    var replay = post(student, "/api/v1/trips/pickup", pickupPayload);
    assertEquals(201, replay.statusCode());
    assertEquals(tripId, ((Number) json.object(replay.body()).get("id")).longValue());
    assertEquals(
        409,
        post(
                student,
                "/api/v1/trips/pickup",
                Map.of(
                    "commandId", cmd,
                    "reservationId", rid,
                    "vehicleCode", "E-027",
                    "expectedReservationVersion", hold.get("version"),
                    "expectedResourceVersion", vehRef.expectedResourceVersion()))
            .statusCode());

    // Anti-hoarding: student with Active trip cannot start a 2nd direct pickup -> 409
    var v3 = ref("VEHICLE", 3L);
    assertEquals(
        409,
        post(
                student,
                "/api/v1/trips/pickup",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleCode", "E-027",
                    "expectedResourceVersion", v3.expectedResourceVersion(),
                    "expectedAllocationVersion", v3.expectedAllocationVersion()))
            .statusCode());
  }

  @Test
  void directWalkInPickupCreatesImplicitReservationAndConsumesAllocation() throws Exception {
    var student = loginAs("student.demo@school.example");
    var vehRef = ref("VEHICLE", 3L); // E-027 at P-A02 (id=2)

    // Missing expectedAllocationVersion on walk-in -> 400
    assertEquals(
        400,
        post(
                student,
                "/api/v1/trips/pickup",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleCode", "E-027",
                    "expectedResourceVersion", vehRef.expectedResourceVersion()))
            .statusCode());

    var trip = directPickup(student, 3L, "E-027");
    long rid = ((Number) trip.get("reservationId")).longValue();
    assertEquals("Active", trip.get("status"));

    var resRow = db.row("select * from reservations where id=?", rid);
    assertEquals("VEHICLE_DIRECT_PICKUP", resRow.get("reservation_type"));
    assertEquals("Active", resRow.get("status"));

    var alloc = db.row("select * from resource_allocations where reference_id=? and resource_type='VEHICLE'", rid);
    assertEquals("CONSUMED", alloc.get("status"));
    assertEquals("UC08", alloc.get("source_use_case"));

    assertEquals("InUse", db.row("select status from vehicles where id=3").get("status"));
    assertEquals("Available", db.row("select status from parking_spaces where id=2").get("status"));
  }

  @Test
  void returnVehicleEnforcesReservedSlotBidirectionalConsistencyNonMonetaryAndRollback() throws Exception {
    var s1 = loginAs("student.demo@school.example");
    var s2 = registerAndLogin("st-ret-" + UUID.randomUUID() + "@school.example", "Student", "2410882");

    var t1 = directPickup(s1, 2L, "E-025");
    long trip1Id = ((Number) t1.get("id")).longValue();
    var t2 = directPickup(s2, 3L, "E-027");
    long trip2Id = ((Number) t2.get("id")).longValue();

    // Student 1 holds P-B04 (id=12) at HUB-B (id=2)
    var parkHold = holdParking(s1, 12L);
    long parkRid = ((Number) parkHold.get("id")).longValue();

    // Student 2 trying to return into Student 1's Reserved slot P-B04 -> 409
    assertEquals(409, post(s2, "/api/v1/trips/return", returnBody(trip2Id, 2L, 12L)).statusCode());

    // Student 1 trying to return to a DIFFERENT slot P-B05 (id=13) while holding P-B04 -> 409 & stays Active
    assertEquals(409, post(s1, "/api/v1/trips/return", returnBody(trip1Id, 2L, 13L)).statusCode());
    assertEquals("Active", db.row("select status from trips where id=?", trip1Id).get("status"));
    assertEquals("InUse", db.row("select status from vehicles where id=2").get("status"));

    // Return into an already Occupied space (P-B01 id=9) or wrong hub (P-A06 id=6 with destHub=2) -> 409 rollback
    assertEquals(409, post(s2, "/api/v1/trips/return", returnBody(trip2Id, 2L, 9L)).statusCode());
    assertEquals(409, post(s2, "/api/v1/trips/return", returnBody(trip2Id, 2L, 6L)).statusCode());
    assertEquals("Active", db.row("select status from trips where id=?", trip2Id).get("status"));

    // Student 1 returns into reserved P-B04 -> 200 Completed, non-monetary, bidirectional consistency
    var retRes = post(s1, "/api/v1/trips/return", returnBody(trip1Id, 2L, 12L));
    assertEquals(200, retRes.statusCode(), retRes.body());
    var done = json.object(retRes.body());
    assertEquals("Completed", done.get("status"));
    assertNotNull(done.get("endedAt"));
    assertFalse(done.containsKey("cost") || done.containsKey("fee") || done.containsKey("price"));

    assertEquals("Completed", db.row("select status from reservations where id=?", parkRid).get("status"));
    assertEquals("CONSUMED", db.row("select status from resource_allocations where reference_id=? and resource_type='PARKING_SPACE'", parkRid).get("status"));
    assertEquals("Occupied", db.row("select status from parking_spaces where id=12").get("status"));

    var vRow = db.row("select status, current_hub_id, current_parking_space_id, needs_charging from vehicles where id=2");
    assertEquals("Available", vRow.get("status"));
    assertEquals(false, vRow.get("needs_charging"));
    assertEquals(2L, ((Number) vRow.get("current_hub_id")).longValue());
    assertEquals(12L, ((Number) vRow.get("current_parking_space_id")).longValue());
  }

  @Test
  void returnBatteryThresholdsAndPostCommitAutoChargingTrigger() throws Exception {
    var s1 = loginAs("student.demo@school.example");
    var s2 = registerAndLogin("st-bat-" + UUID.randomUUID() + "@school.example", "Student", "2410883");

    // 1. Return with battery 50% (<80% threshold per ch3 L14 & ResourceEligibilityPolicy:18)
    var t1 = directPickup(s1, 2L, "E-025");
    long trip1Id = ((Number) t1.get("id")).longValue();
    db.jdbc.update("update vehicles set battery_level=50, resource_version=resource_version+1 where id=2");
    assertEquals(200, post(s1, "/api/v1/trips/return", returnBody(trip1Id, 2L, 12L)).statusCode());
    var v50 = db.row("select status, needs_charging from vehicles where id=2");
    assertEquals("WaitingForCharge", v50.get("status"));
    assertEquals(true, v50.get("needs_charging"));

    // 2. Return with battery 14% (<=15%, <25%, <80%) must transition vehicle AND trigger AutoChargingListener
    var t2 = directPickup(s2, 3L, "E-027");
    long trip2Id = ((Number) t2.get("id")).longValue();
    db.jdbc.update("update vehicles set battery_level=14, resource_version=resource_version+1 where id=3");
    var ret14 = post(s2, "/api/v1/trips/return", returnBody(trip2Id, 2L, 13L));
    assertEquals(200, ret14.statusCode(), ret14.body());

    var v14 = db.row("select status, needs_charging from vehicles where id=3");
    assertEquals("WaitingForCharge", v14.get("status"));
    assertEquals(true, v14.get("needs_charging"));

    assertEquals(
        1,
        db.count("select count(*) from charging_sessions where vehicle_id=3 and request_source='AUTO_POST_RETURN'"),
        "[APP-DEFECT] TripService.returnTrip (L145-160) declares ApplicationEventPublisher and LowBatteryReturned(Long tripId) but never calls events.publishEvent(new LowBatteryReturned(t.getId())), so AutoChargingListener never runs after low-battery return (ch2 UC09 L1330, ch5 L448/L492/L996, trip-local.ps1).");
    assertEquals(true, db.row("select auto_charging_triggered from trips where id=?", trip2Id).get("auto_charging_triggered"));
  }

  @Test
  void postCommitAutoChargingListenerFailureDoesNotRollBackCommittedTrip() throws Exception {
    var student = loginAs("student.demo@school.example");
    var t = directPickup(student, 2L, "E-025");
    long tripId = ((Number) t.get("id")).longValue();
    db.jdbc.update("update vehicles set battery_level=14, resource_version=resource_version+1 where id=2");
    assertEquals(200, post(student, "/api/v1/trips/return", returnBody(tripId, 2L, 12L)).statusCode());

    // Force AutoChargingListener's REQUIRES_NEW insert to fail (charging_sessions.hub_id is NOT NULL)
    db.jdbc.update("delete from charging_sessions where vehicle_id=2 and request_source='AUTO_POST_RETURN'");
    db.jdbc.update("update trips set end_hub_id=null, auto_charging_triggered=false, auto_charging_error=null where id=?", tripId);

    var tx = new TransactionTemplate(manager);
    tx.executeWithoutResult(status -> events.publishEvent(new TripService.LowBatteryReturned(tripId)));

    // Committed Trip must remain Completed; error recorded in auto_charging_error; 0 sessions inserted
    var tripRow = db.row("select status, auto_charging_triggered, auto_charging_error from trips where id=?", tripId);
    assertEquals("Completed", tripRow.get("status"));
    assertEquals(false, tripRow.get("auto_charging_triggered"));
    assertNotNull(tripRow.get("auto_charging_error"));
    assertEquals(0, db.count("select count(*) from charging_sessions where vehicle_id=2"));
    assertEquals("WaitingForCharge", db.row("select status from vehicles where id=2").get("status"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void assistedReturnRequiresInactiveOwnerNonBlankReasonAuditsBothAndDeniesStudent() throws Exception {
    var admin = loginAs("admin.demo@school.example");
    var op = loginAs("operator.demo@school.example");
    var pev = loginAs("pev.demo@school.example");
    var victim = registerAndLogin("st-assist-" + UUID.randomUUID() + "@school.example", "Student", "2410884");
    var victimMe = json.object(http(victim, "GET", "/api/v1/users/me").body());
    long victimId = ((Number) victimMe.get("id")).longValue();

    var trip = directPickup(victim, 2L, "E-025");
    long tripId = ((Number) trip.get("id")).longValue();

    // Student & PrivateEVOwner denied -> 403
    assertEquals(403, http(victim, "GET", "/api/v1/occ/trips/assistance").statusCode());
    assertEquals(403, http(pev, "GET", "/api/v1/occ/trips/assistance").statusCode());
    assertEquals(
        403,
        post(victim, "/api/v1/occ/trips/return", Map.of("reason", "Attempt", "request", returnBody(tripId, 2L, 12L)))
            .statusCode());

    // While owner is Active, trip does not appear in assistance queue
    var beforeAssist = json.object(http(op, "GET", "/api/v1/occ/trips/assistance").body());
    assertEquals(0, ((List<?>) beforeAssist.get("items")).size());

    // Admin deactivates victim -> Inactive
    var deactivate =
        patch(
            admin,
            "/api/v1/admin/users/" + victimId,
            Map.of(
                "role", "Student",
                "status", "Inactive",
                "expectedVersion", victimMe.get("version"),
                "confirmActiveTransactions", true));
    assertEquals(200, deactivate.statusCode(), deactivate.body());

    // Assistance list now shows the stranded trip
    var assistList = json.object(http(op, "GET", "/api/v1/occ/trips/assistance").body());
    var items = (List<Map<String, Object>>) assistList.get("items");
    assertEquals(1, items.size());
    assertEquals(tripId, ((Number) items.getFirst().get("id")).longValue());
    assertEquals("Inactive", items.getFirst().get("ownerStatus"));

    // Blank reason rejected -> 400
    assertEquals(
        400,
        post(op, "/api/v1/occ/trips/return", Map.of("reason", "   ", "request", returnBody(tripId, 2L, 12L)))
            .statusCode());

    // Operator completes assisted return with valid reason -> 200 & audits both Operator actor and Trip owner
    String reason = "Thu hồi xe do tài khoản bị khóa theo UC26";
    var assistRes =
        post(op, "/api/v1/occ/trips/return", Map.of("reason", reason, "request", returnBody(tripId, 2L, 12L)));
    assertEquals(200, assistRes.statusCode(), assistRes.body());
    assertEquals("Completed", json.object(assistRes.body()).get("status"));
    assertEquals("Occupied", db.row("select status from parking_spaces where id=12").get("status"));
    assertEquals("Available", db.row("select status from vehicles where id=2").get("status"));

    var auditRow =
        db.row(
            "select * from audit_logs where use_case_code='UC09' and action_type='ASSIST_RETURN' and target_id=?",
            String.valueOf(tripId));
    assertEquals(2L, ((Number) auditRow.get("actor_user_id")).longValue());
    assertEquals(reason, auditRow.get("reason"));
    var auditedAfter = json.object(auditRow.get("new_value_json"));
    assertEquals(victimId, ((Number) auditedAfter.get("ownerId")).longValue());
    assertEquals("Inactive", auditedAfter.get("ownerStatus"));
  }

  @Test
  void assistedReturnRejectsActiveOwnerWith409Conflict() throws Exception {
    var op = loginAs("operator.demo@school.example");
    var student = loginAs("student.demo@school.example");
    var trip = directPickup(student, 2L, "E-025");
    long tripId = ((Number) trip.get("id")).longValue();

    var res =
        post(
            op,
            "/api/v1/occ/trips/return",
            Map.of("reason", "Attempt assisted return on active owner", "request", returnBody(tripId, 2L, 12L)));
    assertEquals(
        409,
        res.statusCode(),
        "[APP-DEFECT] TripService.returnTrip (L94) throws HttpStatus.FORBIDDEN (403) instead of HttpStatus.CONFLICT (409) when Operator attempts assisted return for an Active owner.");
  }

  @Test
  @SuppressWarnings("unchecked")
  void historyEndpointsPaginateSortDescendingAndIsolateOwners() throws Exception {
    var s1 = loginAs("student.demo@school.example");
    var s2 = registerAndLogin("st-hist-" + UUID.randomUUID() + "@school.example", "Student", "2410885");

    // Student 1 completes 2 trips via reservation + direct pickup
    var hold1 = reserveVehicle(s1, 2L);
    var veh2Ref = ref("VEHICLE", 2L);
    var p1Res =
        post(
            s1,
            "/api/v1/trips/pickup",
            Map.of(
                "commandId", UUID.randomUUID().toString(),
                "reservationId", hold1.get("id"),
                "vehicleCode", "E-025",
                "expectedReservationVersion", hold1.get("version"),
                "expectedResourceVersion", veh2Ref.expectedResourceVersion()));
    assertEquals(201, p1Res.statusCode(), p1Res.body());
    long t1Id = ((Number) json.object(p1Res.body()).get("id")).longValue();
    assertEquals(200, post(s1, "/api/v1/trips/return", returnBody(t1Id, 2L, 12L)).statusCode());

    var t2 = directPickup(s1, 3L, "E-027");
    long t2Id = ((Number) t2.get("id")).longValue();
    assertEquals(200, post(s1, "/api/v1/trips/return", returnBody(t2Id, 2L, 13L)).statusCode());

    // Student 2 completes 1 trip
    var t3 = directPickup(s2, 4L, "E-031");
    long t3Id = ((Number) t3.get("id")).longValue();
    assertEquals(200, post(s2, "/api/v1/trips/return", returnBody(t3Id, 2L, 14L)).statusCode());

    // Student 1 trip history: 2 items, descending startedAt, isolated from Student 2
    var tp0 = json.object(http(s1, "GET", "/api/v1/trips/history?page=0&size=1").body());
    var tp1 = json.object(http(s1, "GET", "/api/v1/trips/history?page=1&size=1").body());
    assertEquals(2, ((Number) tp0.get("totalElements")).intValue());
    assertEquals(2, ((Number) tp0.get("totalPages")).intValue());
    var firstTrip = ((List<Map<String, Object>>) tp0.get("items")).getFirst();
    var secondTrip = ((List<Map<String, Object>>) tp1.get("items")).getFirst();
    assertEquals(t2Id, ((Number) firstTrip.get("id")).longValue());
    assertEquals(t1Id, ((Number) secondTrip.get("id")).longValue());
    assertTrue(
        !OffsetDateTime.parse(firstTrip.get("startedAt").toString())
            .isBefore(OffsetDateTime.parse(secondTrip.get("startedAt").toString())));

    // Student 1 reservation history: 2 items, descending, isolated from Student 2
    var rp0 = json.object(http(s1, "GET", "/api/v1/reservations/history?page=0&size=1").body());
    assertEquals(2, ((Number) rp0.get("totalElements")).intValue());

    // Student 2 sees only own trip & reservation
    var s2Trips = json.object(http(s2, "GET", "/api/v1/trips/history").body());
    assertEquals(1, ((Number) s2Trips.get("totalElements")).intValue());
    assertEquals(t3Id, ((Number) ((List<Map<String, Object>>) s2Trips.get("items")).getFirst().get("id")).longValue());

    // Invalid pagination rejected -> 400
    assertEquals(400, http(s1, "GET", "/api/v1/trips/history?page=-1&size=10").statusCode());
    assertEquals(400, http(s1, "GET", "/api/v1/trips/history?page=0&size=101").statusCode());
    assertEquals(400, http(s1, "GET", "/api/v1/reservations/history?page=0&size=0").statusCode());
  }
}
