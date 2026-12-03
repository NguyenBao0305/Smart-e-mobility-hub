package com.room209.semh.service;

import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.integration.PostgresIntegrationTestSupport;
import com.room209.semh.scheduler.ReservationExpiryJob;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Integration tests for UC06, UC07, UC11, UC13, UC14, UC27, UC29, and NIR-06.
 *
 * <p>Spec conflicts observed against Acceptance Baseline (Option 3A):
 * <ul>
 *   <li>[SPEC-CONFLICT] Reservation timeout: V2 seed ({@code system_configs.reservation_timeout_minutes=60}),
 *       ch2 UC06/UC11/UC08 (60m), and ch4 L48 (60m) conflict with ch2 UC11A/UC08A/NIR-06, ch3, ch6,
 *       USE_CASE_MECHANICS L113, BACKEND_DESIGN L133, and STATE_MODEL (15m, range 5-30).
 *   <li>[SPEC-CONFLICT] UC06/UC07 decoupling & active-trip precondition: docs/USE_CASE_MECHANICS L119/L224
 *       mandates chained UC07 during UC06, whereas ch2 L974, verify-decoupling.ps1, and actual code decouple
 *       them; additionally ch2 L961 & tests/*.ps1 allow UC07 before or during a trip, whereas ch3 L62,
 *       USE_CASE_MECHANICS L128, and LocalReservationService.java:173-177 require an Active trip before UC07.
 *   <li>[SPEC-CONFLICT] UC11 cancel on Active reservation: ch2 UC11A E1 L1055 & ch5 L330 specify HTTP 400,
 *       whereas LocalReservationService.cancel (L206) returns HTTP 409; also ch5 L328 expects an audit log
 *       for UC11 cancellation, whereas LocalReservationService does not record audit_logs.
 *   <li>[SPEC-CONFLICT] UC27 role eligibility: ch2 L1599/L1610 allows Student with auto-upgrade to PrivateEVOwner,
 *       whereas ch5 L207, API_CONTRACT L87, and CatalogController.java:151 restrict POST /catalog/my-vehicles
 *       strictly to PrivateEVOwner (403 for Student).
 *   <li>[SPEC-CONFLICT] UC13 window constraints: ch5 L306 states start >= now + 15m and duration 30m..8h,
 *       whereas LocalReservationService.futureRange (L44) only enforces start > now and end > start.
 * </ul>
 */
public class ReservationServiceTest extends PostgresIntegrationTestSupport {

  @Autowired private ReservationExpiryJob expiryJob;

  private HttpClient loginAs(String email) throws Exception {
    var c = client();
    login(c, email);
    return c;
  }

  private HttpClient registerAndLogin(String email, String role, String studentCode) throws Exception {
    var c = client();
    var token = csrf(c);
    var reg =
        http(
            c,
            "POST",
            "/api/v1/auth/register",
            Map.of(
                "email", email,
                "password", "Demo@123",
                "confirmPassword", "Demo@123",
                "fullName", "QA " + role,
                "studentCode", studentCode,
                "role", role),
            token);
    assertEquals(201, reg.statusCode(), reg.body());
    login(c, email, "Demo@123");
    return c;
  }

  private HttpResponse<String> post(HttpClient c, String path, Object body) throws Exception {
    return http(c, "POST", path, body, csrf(c));
  }

  private Map<String, Object> reserveVehicle(HttpClient c, long vehicleId, String commandId) throws Exception {
    var r = ref("VEHICLE", vehicleId);
    var res =
        post(
            c,
            "/api/v1/reservations/vehicle",
            Map.of(
                "commandId", commandId,
                "vehicleId", vehicleId,
                "expectedResourceVersion", r.expectedResourceVersion(),
                "expectedAllocationVersion", r.expectedAllocationVersion()));
    assertEquals(201, res.statusCode(), res.body());
    return json.object(res.body());
  }

  private Map<String, Object> pickupVehicle(HttpClient c, long vehicleId, String code) throws Exception {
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

  private Map<String, Object> registerPrivateVehicle(
      HttpClient owner, String code, String plate, long typeId, int battery) throws Exception {
    var res =
        post(
            owner,
            "/api/v1/catalog/my-vehicles",
            Map.of(
                "code", code,
                "licensePlate", plate,
                "vehicleTypeId", typeId,
                "initialBatteryLevel", battery));
    assertEquals(201, res.statusCode(), res.body());
    return json.object(res.body());
  }

  private String enc(OffsetDateTime dt) {
    return URLEncoder.encode(dt.toString(), StandardCharsets.UTF_8);
  }

  @Test
  void immediateVehicleHoldCreatesAllocationEnforcesDualVersionGuardsAndIdempotency() throws Exception {
    var student = loginAs("student.demo@school.example");
    String cmd = UUID.randomUUID().toString();
    var beforeRef = ref("VEHICLE", 2L);

    var created = reserveVehicle(student, 2L, cmd);
    long rid = ((Number) created.get("id")).longValue();
    assertEquals("VEHICLE_IMMEDIATE", created.get("type"));
    assertEquals("Confirmed", created.get("status"));

    // Verify configured timeout (V2 seed = 15 minutes)
    var startsAt = OffsetDateTime.parse(created.get("startsAt").toString());
    var expiresAt = OffsetDateTime.parse(created.get("expiresAt").toString());
    assertEquals(15L, Duration.between(startsAt, expiresAt).toMinutes());

    // UC06 and UC07 are decoupled: reserving a vehicle must NOT create a parking hold
    assertEquals(0, db.count("select count(*) from reservations where reservation_type='PARKING_IMMEDIATE'"));

    // Verify physical vehicle and resource_allocations row
    var veh = db.row("select * from vehicles where id=2");
    assertEquals("Reserved", veh.get("status"));
    assertNotNull(veh.get("active_hold_id"));
    assertEquals(3L, ((Number) veh.get("held_by_user_id")).longValue());
    assertTrue(((Number) veh.get("resource_version")).longValue() > beforeRef.expectedResourceVersion());
    assertTrue(((Number) veh.get("allocation_version")).longValue() > beforeRef.expectedAllocationVersion());

    var alloc = db.row("select * from resource_allocations where reference_id=? and resource_type='VEHICLE'", rid);
    assertEquals("ACTIVE", alloc.get("status"));
    assertEquals("IMMEDIATE", alloc.get("allocation_mode"));
    assertEquals("UC06", alloc.get("source_use_case"));
    assertEquals(veh.get("active_hold_id"), alloc.get("hold_id"));

    // Idempotent replay returns same reservation
    var replay =
        post(
            student,
            "/api/v1/reservations/vehicle",
            Map.of(
                "commandId", cmd,
                "vehicleId", 2L,
                "expectedResourceVersion", beforeRef.expectedResourceVersion(),
                "expectedAllocationVersion", beforeRef.expectedAllocationVersion()));
    assertEquals(201, replay.statusCode(), replay.body());
    assertEquals(rid, ((Number) json.object(replay.body()).get("id")).longValue());

    // Same commandId with different payload -> 409
    var v3 = ref("VEHICLE", 3L);
    var conflictReplay =
        post(
            student,
            "/api/v1/reservations/vehicle",
            Map.of(
                "commandId", cmd,
                "vehicleId", 3L,
                "expectedResourceVersion", v3.expectedResourceVersion(),
                "expectedAllocationVersion", v3.expectedAllocationVersion()));
    assertEquals(409, conflictReplay.statusCode());

    // Anti-hoarding: student cannot reserve a 2nd vehicle
    var secondVeh =
        post(
            student,
            "/api/v1/reservations/vehicle",
            Map.of(
                "commandId", UUID.randomUUID().toString(),
                "vehicleId", 3L,
                "expectedResourceVersion", v3.expectedResourceVersion(),
                "expectedAllocationVersion", v3.expectedAllocationVersion()));
    assertEquals(409, secondVeh.statusCode());

    // Second student checks dual version enforcement (stale resourceVersion vs stale allocationVersion)
    var student2 = registerAndLogin("st-dual-" + UUID.randomUUID() + "@school.example", "Student", "2410991");
    var v4 = ref("VEHICLE", 4L);
    assertEquals(
        409,
        post(
                student2,
                "/api/v1/reservations/vehicle",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleId", 4L,
                    "expectedResourceVersion", v4.expectedResourceVersion() + 99,
                    "expectedAllocationVersion", v4.expectedAllocationVersion()))
            .statusCode());
    assertEquals(
        409,
        post(
                student2,
                "/api/v1/reservations/vehicle",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleId", 4L,
                    "expectedResourceVersion", v4.expectedResourceVersion(),
                    "expectedAllocationVersion", v4.expectedAllocationVersion() + 99))
            .statusCode());

    // Eligibility guards: low battery (<25%), OutOfService (E-107 id=11), NOT_VERIFIED (id=16), PRIVATE (id=12)
    db.jdbc.update("update vehicles set battery_level=24 where id=4");
    var lowRef = ref("VEHICLE", 4L);
    assertEquals(
        409,
        post(
                student2,
                "/api/v1/reservations/vehicle",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleId", 4L,
                    "expectedResourceVersion", lowRef.expectedResourceVersion(),
                    "expectedAllocationVersion", lowRef.expectedAllocationVersion()))
            .statusCode());
    for (long badId : List.of(11L, 16L, 12L)) {
      var badRef = ref("VEHICLE", badId);
      assertEquals(
          409,
          post(
                  student2,
                  "/api/v1/reservations/vehicle",
                  Map.of(
                      "commandId", UUID.randomUUID().toString(),
                      "vehicleId", badId,
                      "expectedResourceVersion", badRef.expectedResourceVersion(),
                      "expectedAllocationVersion", badRef.expectedAllocationVersion()))
              .statusCode());
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void immediateParkingHoldRequiresActiveTripAndIsolatesReservedSlotFromOtherUsers() throws Exception {
    var student = loginAs("student.demo@school.example");
    var other = registerAndLogin("st-park-" + UUID.randomUUID() + "@school.example", "Student", "2410992");

    // LocalReservationService.java:173-177 requires an Active trip before UC07 parking hold
    var spaceRef = ref("PARKING_SPACE", 12L); // P-B04 at HUB-B
    var withoutTrip =
        post(
            student,
            "/api/v1/reservations/parking",
            Map.of(
                "commandId", UUID.randomUUID().toString(),
                "parkingSpaceId", 12L,
                "expectedResourceVersion", spaceRef.expectedResourceVersion(),
                "expectedAllocationVersion", spaceRef.expectedAllocationVersion()));
    assertEquals(409, withoutTrip.statusCode(), withoutTrip.body());

    // Start an active trip first, then hold P-B04
    pickupVehicle(student, 2L, "E-025");
    String cmd = UUID.randomUUID().toString();
    var parkRes =
        post(
            student,
            "/api/v1/reservations/parking",
            Map.of(
                "commandId", cmd,
                "parkingSpaceId", 12L,
                "expectedResourceVersion", spaceRef.expectedResourceVersion(),
                "expectedAllocationVersion", spaceRef.expectedAllocationVersion()));
    assertEquals(201, parkRes.statusCode(), parkRes.body());
    var parkBody = json.object(parkRes.body());
    assertEquals("PARKING_IMMEDIATE", parkBody.get("type"));
    assertEquals("Confirmed", parkBody.get("status"));
    assertEquals("Reserved", db.row("select status from parking_spaces where id=12").get("status"));

    // Idempotent replay works
    var replay =
        post(
            student,
            "/api/v1/reservations/parking",
            Map.of(
                "commandId", cmd,
                "parkingSpaceId", 12L,
                "expectedResourceVersion", spaceRef.expectedResourceVersion(),
                "expectedAllocationVersion", spaceRef.expectedAllocationVersion()));
    assertEquals(201, replay.statusCode());
    assertEquals(parkBody.get("id"), json.object(replay.body()).get("id"));

    // Anti-hoarding: cannot reserve a 2nd parking space
    var pB05 = ref("PARKING_SPACE", 13L);
    assertEquals(
        409,
        post(
                student,
                "/api/v1/reservations/parking",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "parkingSpaceId", 13L,
                    "expectedResourceVersion", pB05.expectedResourceVersion(),
                    "expectedAllocationVersion", pB05.expectedAllocationVersion()))
            .statusCode());

    // Owner sees P-B04 in HUB-B availability; other user does NOT see P-B04
    var ownerAvail = json.object(http(student, "GET", "/api/v1/catalog/hubs/2/availability").body());
    var ownerSpaces = (List<Map<String, Object>>) ownerAvail.get("availableParkingSpaces");
    assertTrue(ownerSpaces.stream().anyMatch(s -> ((Number) s.get("id")).longValue() == 12L));

    var otherAvail = json.object(http(other, "GET", "/api/v1/catalog/hubs/2/availability").body());
    var otherSpaces = (List<Map<String, Object>>) otherAvail.get("availableParkingSpaces");
    assertTrue(otherSpaces.stream().noneMatch(s -> ((Number) s.get("id")).longValue() == 12L));
  }

  @Test
  void cancellationEnforcesOwnershipRejectsActiveReleasesOnlyOwnHoldAndChecksIdempotency() throws Exception {
    var student = loginAs("student.demo@school.example");
    var other = registerAndLogin("st-cancel-" + UUID.randomUUID() + "@school.example", "Student", "2410993");

    // 1. Vehicle hold cancellation (UC11A)
    var vehHold = reserveVehicle(student, 2L, UUID.randomUUID().toString());
    long vehResId = ((Number) vehHold.get("id")).longValue();
    long vehResVer = ((Number) vehHold.get("version")).longValue();

    // Other user cannot cancel -> 403
    assertEquals(
        403,
        post(
                other,
                "/api/v1/reservations/" + vehResId + "/cancel",
                Map.of("commandId", UUID.randomUUID().toString(), "expectedVersion", vehResVer))
            .statusCode());

    // Owner cancels vehicle hold -> 200 Cancelled, vehicle restored to Available
    String cancelVehCmd = UUID.randomUUID().toString();
    var cancelVehRes =
        post(
            student,
            "/api/v1/reservations/" + vehResId + "/cancel",
            Map.of("commandId", cancelVehCmd, "expectedVersion", vehResVer));
    assertEquals(200, cancelVehRes.statusCode(), cancelVehRes.body());
    assertEquals("Cancelled", json.object(cancelVehRes.body()).get("status"));
    assertEquals("Available", db.row("select status from vehicles where id=2").get("status"));
    assertNull(db.row("select active_hold_id from vehicles where id=2").get("active_hold_id"));

    // Same commandId + same payload replays 200; same commandId + different payload -> 409
    assertEquals(
        200,
        post(
                student,
                "/api/v1/reservations/" + vehResId + "/cancel",
                Map.of("commandId", cancelVehCmd, "expectedVersion", vehResVer))
            .statusCode());
    assertEquals(
        409,
        post(
                student,
                "/api/v1/reservations/" + vehResId + "/cancel",
                Map.of("commandId", cancelVehCmd, "expectedVersion", vehResVer + 1))
            .statusCode());

    // 2. Active trip reservation cannot be cancelled via UC11 -> 409, while own parking hold releases only itself
    var trip = pickupVehicle(student, 2L, "E-025");
    long activeResId = ((Number) trip.get("reservationId")).longValue();
    long activeResVer = ((Number) db.row("select version from reservations where id=?", activeResId).get("version")).longValue();
    assertEquals(
        409,
        post(
                student,
                "/api/v1/reservations/" + activeResId + "/cancel",
                Map.of("commandId", UUID.randomUUID().toString(), "expectedVersion", activeResVer))
            .statusCode());

    var spaceRef = ref("PARKING_SPACE", 12L);
    var parkRes =
        post(
            student,
            "/api/v1/reservations/parking",
            Map.of(
                "commandId", UUID.randomUUID().toString(),
                "parkingSpaceId", 12L,
                "expectedResourceVersion", spaceRef.expectedResourceVersion(),
                "expectedAllocationVersion", spaceRef.expectedAllocationVersion()));
    assertEquals(201, parkRes.statusCode(), parkRes.body());
    var parkBody = json.object(parkRes.body());

    var cancelPark =
        post(
            student,
            "/api/v1/reservations/" + parkBody.get("id") + "/cancel",
            Map.of("commandId", UUID.randomUUID().toString(), "expectedVersion", parkBody.get("version")));
    assertEquals(200, cancelPark.statusCode(), cancelPark.body());
    assertEquals("Available", db.row("select status from parking_spaces where id=12").get("status"));
    // Active trip & vehicle reservation must remain intact!
    assertEquals("Active", db.row("select status from reservations where id=?", activeResId).get("status"));
    assertEquals("InUse", db.row("select status from vehicles where id=2").get("status"));
  }

  @Test
  void expiryJobExpiresOverdueConfirmedHoldViaInjectedClockAdvance() throws Exception {
    var student = loginAs("student.demo@school.example");
    var hold = reserveVehicle(student, 2L, UUID.randomUUID().toString());
    long rid = ((Number) hold.get("id")).longValue();

    clock.advance(3660); // > 60 minutes timeout
    expiryJob.expire();

    assertEquals(
        "Expired",
        db.row("select status from reservations where id=?", rid).get("status"),
        "[APP-DEFECT] ReservationExpiryJob (L21) & LocalReservationService.expire (L223) call OffsetDateTime.now() instead of injected Clock, so clock.advance(...) fails to expire Confirmed holds (NIR-06).");
    assertEquals("Available", db.row("select status from vehicles where id=2").get("status"));
  }

  @Test
  void expiryJobAutoCompletesOverduePrivateParkingViaInjectedClockAdvance() throws Exception {
    var owner = loginAs("pev.demo@school.example");
    var now = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    var spaceRef = ref("PARKING_SPACE", 18L); // P-C04
    var adv =
        post(
            owner,
            "/api/v1/reservations/parking/advance",
            Map.of(
                "commandId", UUID.randomUUID().toString(),
                "vehicleId", 12L,
                "parkingSpaceId", 18L,
                "startTime", now.plusMinutes(5).toString(),
                "endTime", now.plusMinutes(20).toString(),
                "expectedResourceVersion", spaceRef.expectedResourceVersion(),
                "expectedAllocationVersion", spaceRef.expectedAllocationVersion()));
    assertEquals(201, adv.statusCode(), adv.body());
    var advBody = json.object(adv.body());
    long rid = ((Number) advBody.get("id")).longValue();

    // Move start_time into window so check-in succeeds, keep end_time in future relative to clock & wall
    db.jdbc.update(
        "update reservations set start_time=now()-interval '1 minute', end_time=now()+interval '10 minutes', expires_at=now()+interval '10 minutes' where id=?",
        rid);
    var checkIn =
        post(
            owner,
            "/api/v1/reservations/" + rid + "/check-in",
            Map.of("commandId", UUID.randomUUID().toString(), "expectedVersion", advBody.get("version")));
    assertEquals(200, checkIn.statusCode(), checkIn.body());
    assertEquals("Active", json.object(checkIn.body()).get("status"));

    clock.advance(700); // > 10 minutes past end_time
    expiryJob.expire();

    assertEquals(
        "Completed",
        db.row("select status from reservations where id=?", rid).get("status"),
        "[APP-DEFECT] ReservationExpiryJob (L21) & LocalReservationService.autoCompleteOverdueParking (L321) call OffsetDateTime.now() instead of injected Clock, so clock.advance(...) fails to auto-complete overdue private parking (NIR-06).");
    assertEquals("Available", db.row("select status from parking_spaces where id=18").get("status"));
  }

  @Test
  void expiryJobReleasesPastDueVehicleHoldProtectsParkingHoldDuringActiveTripAndAutoCompletesPastPrivateParking()
      throws Exception {
    var student = loginAs("student.demo@school.example");
    var hold = reserveVehicle(student, 2L, UUID.randomUUID().toString());
    long vehRid = ((Number) hold.get("id")).longValue();
    db.jdbc.update("update reservations set expires_at = now() - interval '1 minute' where id=?", vehRid);

    // Student 2 has active trip + overdue PARKING_IMMEDIATE hold -> must NOT expire while trip is Active
    var st2 = registerAndLogin("st-keep-" + UUID.randomUUID() + "@school.example", "Student", "2410994");
    pickupVehicle(st2, 3L, "E-027");
    var pRef = ref("PARKING_SPACE", 12L);
    var pHold =
        post(
            st2,
            "/api/v1/reservations/parking",
            Map.of(
                "commandId", UUID.randomUUID().toString(),
                "parkingSpaceId", 12L,
                "expectedResourceVersion", pRef.expectedResourceVersion(),
                "expectedAllocationVersion", pRef.expectedAllocationVersion()));
    assertEquals(201, pHold.statusCode(), pHold.body());
    long parkRid = ((Number) json.object(pHold.body()).get("id")).longValue();
    db.jdbc.update("update reservations set expires_at = now() - interval '1 minute' where id=?", parkRid);

    // Private EV owner checked in, now overdue end_time
    var owner = loginAs("pev.demo@school.example");
    var cRef = ref("PARKING_SPACE", 18L);
    var futureStart = OffsetDateTime.now().plusMinutes(10).truncatedTo(ChronoUnit.MICROS);
    var adv =
        post(
            owner,
            "/api/v1/reservations/parking/advance",
            Map.of(
                "commandId", UUID.randomUUID().toString(),
                "vehicleId", 12L,
                "parkingSpaceId", 18L,
                "startTime", futureStart.toString(),
                "endTime", futureStart.plusMinutes(30).toString(),
                "expectedResourceVersion", cRef.expectedResourceVersion(),
                "expectedAllocationVersion", cRef.expectedAllocationVersion()));
    assertEquals(201, adv.statusCode(), adv.body());
    var advBody = json.object(adv.body());
    long advId = ((Number) advBody.get("id")).longValue();
    db.jdbc.update(
        "update reservations set start_time=now()-interval '5 minutes', end_time=now()+interval '5 minutes', expires_at=now()+interval '5 minutes' where id=?",
        advId);
    assertEquals(
        200,
        post(
                owner,
                "/api/v1/reservations/" + advId + "/check-in",
                Map.of("commandId", UUID.randomUUID().toString(), "expectedVersion", advBody.get("version")))
            .statusCode());
    db.jdbc.update("update reservations set end_time = now() - interval '1 minute' where id=?", advId);

    expiryJob.expire();

    assertEquals("Expired", db.row("select status from reservations where id=?", vehRid).get("status"));
    assertEquals("Available", db.row("select status from vehicles where id=2").get("status"));
    assertEquals("EXPIRED", db.row("select status from resource_allocations where reference_id=? and resource_type='VEHICLE'", vehRid).get("status"));

    assertEquals("Confirmed", db.row("select status from reservations where id=?", parkRid).get("status"));
    assertEquals("Reserved", db.row("select status from parking_spaces where id=12").get("status"));

    assertEquals("Completed", db.row("select status from reservations where id=?", advId).get("status"));
    assertEquals("Available", db.row("select status from parking_spaces where id=18").get("status"));
    assertNull(db.row("select current_parking_space_id from vehicles where id=12").get("current_parking_space_id"));
    assertNull(db.row("select current_hub_id from vehicles where id=12").get("current_hub_id"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void privateEvRegistrationSupportsTwoWheelersAuditsUc27RejectsDuplicatesAndDeniesStudent() throws Exception {
    var owner = loginAs("pev.demo@school.example");
    var student = loginAs("student.demo@school.example");

    // Student denied -> 403
    assertEquals(
        403,
        post(
                student,
                "/api/v1/catalog/my-vehicles",
                Map.of(
                    "code", "PEV-ST-01",
                    "licensePlate", "59X3-000.01",
                    "vehicleTypeId", 1L,
                    "initialBatteryLevel", 80))
            .statusCode());

    // Register E_BIKE and E_SCOOTER
    var bike = registerPrivateVehicle(owner, "PEV-QA-BIKE", "59MĐ1-111.22", 1L, 92);
    long bikeId = ((Number) bike.get("id")).longValue();
    assertNull(bike.get("hubId"));

    var bikeRow = db.row("select * from vehicles where id=?", bikeId);
    assertEquals("PRIVATE", bikeRow.get("ownership_type"));
    assertEquals("VERIFIED", bikeRow.get("readiness"));
    assertEquals("Available", bikeRow.get("status"));
    assertNull(bikeRow.get("current_hub_id"));
    assertNull(bikeRow.get("current_parking_space_id"));
    assertEquals(1, db.count("select count(*) from audit_logs where use_case_code='UC27' and action_type='REGISTER_PRIVATE_VEHICLE' and target_id=?", String.valueOf(bikeId)));

    var scooter = registerPrivateVehicle(owner, "PEV-QA-SCT", "59X3-888.99", 2L, 77);
    assertEquals("PEV-QA-SCT", scooter.get("code"));

    // Excluded from shared catalog search, visible in /catalog/my-vehicles
    var search = json.object(http(student, "GET", "/api/v1/catalog/search?keyword=PEV-QA").body());
    assertEquals(0, ((List<?>) search.get("items")).size());
    var myVehicles = (List<Map<String, Object>>) json.read(http(owner, "GET", "/api/v1/catalog/my-vehicles").body());
    assertTrue(myVehicles.stream().anyMatch(v -> "PEV-QA-BIKE".equals(v.get("code"))));
    assertTrue(myVehicles.stream().anyMatch(v -> "PEV-QA-SCT".equals(v.get("code"))));

    // Duplicate code -> 409, duplicate licensePlate -> 409
    assertEquals(
        409,
        post(
                owner,
                "/api/v1/catalog/my-vehicles",
                Map.of("code", "PEV-QA-BIKE", "licensePlate", "59X3-777.66", "vehicleTypeId", 1L, "initialBatteryLevel", 90))
            .statusCode());
    assertEquals(
        409,
        post(
                owner,
                "/api/v1/catalog/my-vehicles",
                Map.of("code", "PEV-QA-NEW", "licensePlate", "59X3-123.45", "vehicleTypeId", 2L, "initialBatteryLevel", 90))
            .statusCode());
  }

  @Test
  @SuppressWarnings("unchecked")
  void advanceParkingAllowsAdjacentWindowsRejectsOverlapEnforcesBrAdv01AndCheckInOutLifecycle() throws Exception {
    var owner1 = loginAs("pev.demo@school.example");
    var owner2 = registerAndLogin("pev2-" + UUID.randomUUID() + "@school.example", "PrivateEVOwner", "2410995");
    var owner2Veh = registerPrivateVehicle(owner2, "PEV-QA-02", "59X3-222.33", 2L, 85);
    long owner2VehId = ((Number) owner2Veh.get("id")).longValue();

    var student = loginAs("student.demo@school.example");
    var t0 = OffsetDateTime.now().plusHours(2).truncatedTo(ChronoUnit.MINUTES);
    var t1 = t0.plusHours(2);
    var t2 = t1.plusHours(2);

    // Student denied on UC13 endpoints -> 403
    assertEquals(
        403,
        http(student, "GET", "/api/v1/reservations/parking/options?vehicleId=12&hubId=3&startTime=" + enc(t0) + "&endTime=" + enc(t1))
            .statusCode());

    // Owner1 queries options & books P-C04 (id=18) for [t0, t1)
    var optsRes =
        http(owner1, "GET", "/api/v1/reservations/parking/options?vehicleId=12&hubId=3&startTime=" + enc(t0) + "&endTime=" + enc(t1));
    assertEquals(200, optsRes.statusCode(), optsRes.body());
    var opts = (List<Map<String, Object>>) json.read(optsRes.body());
    assertTrue(opts.stream().anyMatch(o -> ((Number) o.get("id")).longValue() == 18L));

    var pC04Ref = ref("PARKING_SPACE", 18L);
    var adv1Res =
        post(
            owner1,
            "/api/v1/reservations/parking/advance",
            Map.of(
                "commandId", UUID.randomUUID().toString(),
                "vehicleId", 12L,
                "parkingSpaceId", 18L,
                "startTime", t0.toString(),
                "endTime", t1.toString(),
                "expectedResourceVersion", pC04Ref.expectedResourceVersion(),
                "expectedAllocationVersion", pC04Ref.expectedAllocationVersion()));
    assertEquals(201, adv1Res.statusCode(), adv1Res.body());
    var adv1 = json.object(adv1Res.body());
    long adv1Id = ((Number) adv1.get("id")).longValue();
    assertEquals("PRIVATE_PARKING_ADVANCE", adv1.get("type"));
    assertEquals("Confirmed", adv1.get("status"));

    // AllocationMode.FUTURE does NOT mutate physical parking_spaces.status
    assertEquals("Available", db.row("select status from parking_spaces where id=18").get("status"));
    assertEquals("FUTURE", db.row("select allocation_mode from resource_allocations where reference_id=? and resource_type='PARKING_SPACE'", adv1Id).get("allocation_mode"));

    // BR-ADV-01: same owner cannot book a 2nd Confirmed/Active advance parking even in adjacent window
    var pC05Ref = ref("PARKING_SPACE", 19L);
    assertEquals(
        409,
        http(owner1, "GET", "/api/v1/reservations/parking/options?vehicleId=12&hubId=3&startTime=" + enc(t1) + "&endTime=" + enc(t2))
            .statusCode());
    assertEquals(
        409,
        post(
                owner1,
                "/api/v1/reservations/parking/advance",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleId", 12L,
                    "parkingSpaceId", 19L,
                    "startTime", t1.toString(),
                    "endTime", t2.toString(),
                    "expectedResourceVersion", pC05Ref.expectedResourceVersion(),
                    "expectedAllocationVersion", pC05Ref.expectedAllocationVersion()))
            .statusCode());

    // Owner2 rejected on overlapping window [t0+30m, t1+30m) on P-C04 -> 409
    var pC04After1 = ref("PARKING_SPACE", 18L);
    assertEquals(
        409,
        post(
                owner2,
                "/api/v1/reservations/parking/advance",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleId", owner2VehId,
                    "parkingSpaceId", 18L,
                    "startTime", t0.plusMinutes(30).toString(),
                    "endTime", t1.plusMinutes(30).toString(),
                    "expectedResourceVersion", pC04After1.expectedResourceVersion(),
                    "expectedAllocationVersion", pC04After1.expectedAllocationVersion()))
            .statusCode());

    // Owner2 ALLOWED on adjacent window [t1, t2) on the SAME space P-C04 -> 201
    var adjRes =
        post(
                owner2,
                "/api/v1/reservations/parking/advance",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleId", owner2VehId,
                    "parkingSpaceId", 18L,
                    "startTime", t1.toString(),
                    "endTime", t2.toString(),
                    "expectedResourceVersion", pC04After1.expectedResourceVersion(),
                    "expectedAllocationVersion", pC04After1.expectedAllocationVersion()));
    assertEquals(201, adjRes.statusCode(), adjRes.body());

    // Early check-in before start_time rejected -> 409
    assertEquals(
        409,
        post(
                owner1,
                "/api/v1/reservations/" + adv1Id + "/check-in",
                Map.of("commandId", UUID.randomUUID().toString(), "expectedVersion", adv1.get("version")))
            .statusCode());

    // On-time check-in -> Active, ParkingSpace Occupied, hub & space assigned to vehicle
    db.jdbc.update(
        "update reservations set start_time=now()-interval '2 minutes', end_time=now()+interval '30 minutes', expires_at=now()+interval '30 minutes' where id=?",
        adv1Id);
    var checkInRes =
        post(
            owner1,
            "/api/v1/reservations/" + adv1Id + "/check-in",
            Map.of("commandId", UUID.randomUUID().toString(), "expectedVersion", adv1.get("version")));
    assertEquals(200, checkInRes.statusCode(), checkInRes.body());
    var checkedIn = json.object(checkInRes.body());
    assertEquals("Active", checkedIn.get("status"));
    assertEquals("Occupied", db.row("select status from parking_spaces where id=18").get("status"));
    var vehIn = db.row("select current_hub_id, current_parking_space_id from vehicles where id=12");
    assertEquals(3L, ((Number) vehIn.get("current_hub_id")).longValue());
    assertEquals(18L, ((Number) vehIn.get("current_parking_space_id")).longValue());

    // Check-out -> Completed, ParkingSpace Available, vehicle location cleared
    var checkOutRes =
        post(
            owner1,
            "/api/v1/reservations/" + adv1Id + "/check-out",
            Map.of("commandId", UUID.randomUUID().toString(), "expectedVersion", checkedIn.get("version")));
    assertEquals(200, checkOutRes.statusCode(), checkOutRes.body());
    assertEquals("Completed", json.object(checkOutRes.body()).get("status"));
    assertEquals("Available", db.row("select status from parking_spaces where id=18").get("status"));
    var vehOut = db.row("select current_hub_id, current_parking_space_id from vehicles where id=12");
    assertNull(vehOut.get("current_hub_id"));
    assertNull(vehOut.get("current_parking_space_id"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void privateChargingSchedulesCompatiblePortEnforcesSingleUnfinishedSessionAndSupportsCancel() throws Exception {
    var owner = loginAs("pev.demo@school.example");
    var student = loginAs("student.demo@school.example");
    var start = OffsetDateTime.now(clock).plusHours(2).truncatedTo(ChronoUnit.MICROS);
    var end = start.plusHours(1);

    assertEquals(
        403,
        post(
                student,
                "/api/v1/charging/schedules/options",
                Map.of("vehicleId", 12L, "hubId", 1L, "startTime", start.toString(), "endTime", end.toString()))
            .statusCode());

    var optsRes =
        post(
            owner,
            "/api/v1/charging/schedules/options",
            Map.of("vehicleId", 12L, "hubId", 1L, "startTime", start.toString(), "endTime", end.toString()));
    assertEquals(200, optsRes.statusCode(), optsRes.body());
    var opts = (List<Map<String, Object>>) json.read(optsRes.body());
    assertFalse(opts.isEmpty());
    var cp = opts.getFirst();
    long cpId = ((Number) cp.get("id")).longValue();

    var vehRef = ref("VEHICLE", 12L);
    var cpRef = ref("CHARGING_POINT", cpId);
    var schedRes =
        post(
            owner,
            "/api/v1/charging/schedules",
            Map.of(
                "commandId", UUID.randomUUID().toString(),
                "vehicleId", 12L,
                "hubId", 1L,
                "chargingPointId", cpId,
                "startTime", start.toString(),
                "endTime", end.toString(),
                "versions",
                    List.of(
                        Map.of(
                            "resourceType", "VEHICLE",
                            "resourceId", 12L,
                            "expectedResourceVersion", vehRef.expectedResourceVersion(),
                            "expectedAllocationVersion", vehRef.expectedAllocationVersion()),
                        Map.of(
                            "resourceType", "CHARGING_POINT",
                            "resourceId", cpId,
                            "expectedResourceVersion", cpRef.expectedResourceVersion(),
                            "expectedAllocationVersion", cpRef.expectedAllocationVersion()))));
    assertEquals(201, schedRes.statusCode(), schedRes.body());
    var sched = json.object(schedRes.body());
    assertEquals("Scheduled", sched.get("status"));
    assertEquals("Available", db.row("select status from charging_points where id=?", cpId).get("status"));

    // Max 1 unfinished charging session enforced on options & schedules -> 409
    assertEquals(
        409,
        post(
                owner,
                "/api/v1/charging/schedules/options",
                Map.of(
                    "vehicleId", 12L,
                    "hubId", 1L,
                    "startTime", end.plusHours(1).toString(),
                    "endTime", end.plusHours(2).toString()))
            .statusCode());
    var vehRef2 = ref("VEHICLE", 12L);
    var cp2Ref = ref("CHARGING_POINT", 2L);
    assertEquals(
        409,
        post(
                owner,
                "/api/v1/charging/schedules",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleId", 12L,
                    "hubId", 1L,
                    "chargingPointId", 2L,
                    "startTime", end.plusHours(1).toString(),
                    "endTime", end.plusHours(2).toString(),
                    "versions",
                        List.of(
                            Map.of(
                                "resourceType", "VEHICLE",
                                "resourceId", 12L,
                                "expectedResourceVersion", vehRef2.expectedResourceVersion(),
                                "expectedAllocationVersion", vehRef2.expectedAllocationVersion()),
                            Map.of(
                                "resourceType", "CHARGING_POINT",
                                "resourceId", 2L,
                                "expectedResourceVersion", cp2Ref.expectedResourceVersion(),
                                "expectedAllocationVersion", cp2Ref.expectedAllocationVersion()))))
            .statusCode());

    // Cancel frees allocations and allows booking again
    var cancelRes =
        post(
            owner,
            "/api/v1/charging/sessions/" + sched.get("sessionId") + "/cancel",
            Map.of("commandId", UUID.randomUUID().toString(), "expectedVersion", sched.get("version")));
    assertEquals(200, cancelRes.statusCode(), cancelRes.body());
    assertEquals("Cancelled", json.object(cancelRes.body()).get("status"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void privateChargingEnforcesConnectorCompatibilityBetweenVehicleAndChargingPoint() throws Exception {
    var admin = loginAs("admin.demo@school.example");
    var owner = loginAs("pev.demo@school.example");

    // Create a CCS2 charging point at HUB-C (ResourceManagementService creates it VERIFIED/Available)
    var createCp =
        post(
            admin,
            "/api/v1/admin/charging-points",
            Map.of("code", "CP-C-CCS2", "hubId", 3L, "connectorType", "CCS2", "maxPowerKw", 22.0));
    assertEquals(201, createCp.statusCode(), createCp.body());
    var cp = json.object(createCp.body());
    long ccs2Id = ((Number) cp.get("id")).longValue();

    var start = OffsetDateTime.now(clock).plusHours(2).truncatedTo(ChronoUnit.MICROS);
    var end = start.plusHours(1);
    var optsRes =
        post(
            owner,
            "/api/v1/charging/schedules/options",
            Map.of("vehicleId", 12L, "hubId", 3L, "startTime", start.toString(), "endTime", end.toString()));
    assertEquals(200, optsRes.statusCode());
    var opts = (List<Map<String, Object>>) json.read(optsRes.body());
    var vehRef = ref("VEHICLE", 12L);
    var cpRef = ref("CHARGING_POINT", ccs2Id);
    var bookIncompatible =
        post(
            owner,
            "/api/v1/charging/schedules",
            Map.of(
                "commandId", UUID.randomUUID().toString(),
                "vehicleId", 12L,
                "hubId", 3L,
                "chargingPointId", ccs2Id,
                "startTime", start.toString(),
                "endTime", end.toString(),
                "versions",
                    List.of(
                        Map.of(
                            "resourceType", "VEHICLE",
                            "resourceId", 12L,
                            "expectedResourceVersion", vehRef.expectedResourceVersion(),
                            "expectedAllocationVersion", vehRef.expectedAllocationVersion()),
                        Map.of(
                            "resourceType", "CHARGING_POINT",
                            "resourceId", ccs2Id,
                            "expectedResourceVersion", cpRef.expectedResourceVersion(),
                            "expectedAllocationVersion", cpRef.expectedAllocationVersion()))));

    assertAll(
        () ->
            assertTrue(
                opts.stream().noneMatch(o -> ((Number) o.get("id")).longValue() == ccs2Id),
                "[APP-DEFECT] StudentChargingController.options (L49) passes requiredConnector=null and ResourceEligibilityPolicy.evaluateChargingPoint (L113-137) never validates ConnectorType compatibility, returning CCS2 point for STANDARD vehicle (UC14 E1 L1567)."),
        () ->
            assertTrue(
                bookIncompatible.statusCode() == 400 || bookIncompatible.statusCode() == 409,
                "[APP-DEFECT] ChargingService.scheduleByOwner (L957-1062) does not reject incompatible ConnectorType (STANDARD vehicle on CCS2 point), returning HTTP "
                    + bookIncompatible.statusCode()
                    + " instead of 400/409."));
  }
}
