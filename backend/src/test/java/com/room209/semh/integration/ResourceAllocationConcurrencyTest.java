package com.room209.semh.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.api.dto.common.ResourceVersionRef;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Concurrency, optimistic-locking, and PostgreSQL GiST exclusion tests for NFR-04 and UC29
 * using {@link CyclicBarrier} across independent HTTP sessions and raw database constraints.
 */
public class ResourceAllocationConcurrencyTest extends PostgresIntegrationTestSupport {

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
                "fullName", "QA Concurrency " + studentCode,
                "studentCode", studentCode,
                "role", role),
            csrf(c));
    assertEquals(201, reg.statusCode(), reg.body());
    login(c, email, "Demo@123");
    return c;
  }

  private long registerPrivateVehicle(HttpClient owner, String code, String plate) throws Exception {
    var res =
        http(
            owner,
            "POST",
            "/api/v1/catalog/my-vehicles",
            Map.of(
                "code", code,
                "licensePlate", plate,
                "vehicleTypeId", 2L,
                "initialBatteryLevel", 80),
            csrf(owner));
    assertEquals(201, res.statusCode(), res.body());
    return ((Number) json.object(res.body()).get("id")).longValue();
  }

  private List<Integer> raceTwo(Callable<Integer> first, Callable<Integer> second) throws Exception {
    var pool = Executors.newFixedThreadPool(2);
    try {
      Future<Integer> f1 = pool.submit(first);
      Future<Integer> f2 = pool.submit(second);
      return List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS))
          .stream()
          .sorted()
          .toList();
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void concurrentVehicleReservationYieldsOneWinnerAndOne409Conflict() throws Exception {
    var s1 = loginAs("student.demo@school.example");
    var s2 = registerAndLogin("conc-veh-" + UUID.randomUUID() + "@school.example", "Student", "2410701");

    var csrf1 = csrf(s1);
    var csrf2 = csrf(s2);
    ResourceVersionRef vRef = ref("VEHICLE", 2L);
    var barrier = new CyclicBarrier(2);

    var statuses =
        raceTwo(
            () -> {
              barrier.await(10, TimeUnit.SECONDS);
              return http(
                      s1,
                      "POST",
                      "/api/v1/reservations/vehicle",
                      Map.of(
                          "commandId", UUID.randomUUID().toString(),
                          "vehicleId", 2L,
                          "expectedResourceVersion", vRef.expectedResourceVersion(),
                          "expectedAllocationVersion", vRef.expectedAllocationVersion()),
                      csrf1)
                  .statusCode();
            },
            () -> {
              barrier.await(10, TimeUnit.SECONDS);
              return http(
                      s2,
                      "POST",
                      "/api/v1/reservations/vehicle",
                      Map.of(
                          "commandId", UUID.randomUUID().toString(),
                          "vehicleId", 2L,
                          "expectedResourceVersion", vRef.expectedResourceVersion(),
                          "expectedAllocationVersion", vRef.expectedAllocationVersion()),
                      csrf2)
                  .statusCode();
            });

    assertEquals(List.of(201, 409), statuses);
    assertEquals(1, db.count("select count(*) from reservations where vehicle_id=2 and status='Confirmed'"));
    assertEquals(1, db.count("select count(*) from resource_allocations where resource_type='VEHICLE' and resource_id=2 and status='ACTIVE'"));
    assertEquals("Reserved", db.row("select status from vehicles where id=2").get("status"));
  }

  @Test
  void concurrentParkingSpaceReservationYieldsOneWinnerAndOne409Conflict() throws Exception {
    var s1 = loginAs("student.demo@school.example");
    var s2 = registerAndLogin("conc-park-" + UUID.randomUUID() + "@school.example", "Student", "2410702");

    // Both students must have an Active trip before calling UC07
    var v2 = ref("VEHICLE", 2L);
    assertEquals(
        201,
        http(
                s1,
                "POST",
                "/api/v1/trips/pickup",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleCode", "E-025",
                    "expectedResourceVersion", v2.expectedResourceVersion(),
                    "expectedAllocationVersion", v2.expectedAllocationVersion()),
                csrf(s1))
            .statusCode());
    var v3 = ref("VEHICLE", 3L);
    assertEquals(
        201,
        http(
                s2,
                "POST",
                "/api/v1/trips/pickup",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleCode", "E-027",
                    "expectedResourceVersion", v3.expectedResourceVersion(),
                    "expectedAllocationVersion", v3.expectedAllocationVersion()),
                csrf(s2))
            .statusCode());

    var csrf1 = csrf(s1);
    var csrf2 = csrf(s2);
    ResourceVersionRef pRef = ref("PARKING_SPACE", 12L); // P-B04
    var barrier = new CyclicBarrier(2);

    var statuses =
        raceTwo(
            () -> {
              barrier.await(10, TimeUnit.SECONDS);
              return http(
                      s1,
                      "POST",
                      "/api/v1/reservations/parking",
                      Map.of(
                          "commandId", UUID.randomUUID().toString(),
                          "parkingSpaceId", 12L,
                          "expectedResourceVersion", pRef.expectedResourceVersion(),
                          "expectedAllocationVersion", pRef.expectedAllocationVersion()),
                      csrf1)
                  .statusCode();
            },
            () -> {
              barrier.await(10, TimeUnit.SECONDS);
              return http(
                      s2,
                      "POST",
                      "/api/v1/reservations/parking",
                      Map.of(
                          "commandId", UUID.randomUUID().toString(),
                          "parkingSpaceId", 12L,
                          "expectedResourceVersion", pRef.expectedResourceVersion(),
                          "expectedAllocationVersion", pRef.expectedAllocationVersion()),
                      csrf2)
                  .statusCode();
            });

    assertEquals(List.of(201, 409), statuses);
    assertEquals(1, db.count("select count(*) from reservations where parking_space_id=12 and status='Confirmed'"));
    assertEquals(1, db.count("select count(*) from resource_allocations where resource_type='PARKING_SPACE' and resource_id=12 and status='ACTIVE'"));
    assertEquals("Reserved", db.row("select status from parking_spaces where id=12").get("status"));
  }

  @Test
  void concurrentOverlappingFutureParkingAndGistExclusionYieldOneWinnerAndOne409() throws Exception {
    var o1 = loginAs("pev.demo@school.example");
    var o2 = registerAndLogin("conc-adv-" + UUID.randomUUID() + "@school.example", "PrivateEVOwner", "2410703");
    long v2Id = registerPrivateVehicle(o2, "PEV-CONC-1", "59X3-701.01");

    var csrf1 = csrf(o1);
    var csrf2 = csrf(o2);
    var pRef = ref("PARKING_SPACE", 18L); // P-C04
    var t0 = OffsetDateTime.now(clock).plusHours(2).truncatedTo(ChronoUnit.MINUTES);
    var barrier = new CyclicBarrier(2);

    var statuses =
        raceTwo(
            () -> {
              barrier.await(10, TimeUnit.SECONDS);
              return http(
                      o1,
                      "POST",
                      "/api/v1/reservations/parking/advance",
                      Map.of(
                          "commandId", UUID.randomUUID().toString(),
                          "vehicleId", 12L,
                          "parkingSpaceId", 18L,
                          "startTime", t0.toString(),
                          "endTime", t0.plusHours(2).toString(),
                          "expectedResourceVersion", pRef.expectedResourceVersion(),
                          "expectedAllocationVersion", pRef.expectedAllocationVersion()),
                      csrf1)
                  .statusCode();
            },
            () -> {
              barrier.await(10, TimeUnit.SECONDS);
              return http(
                      o2,
                      "POST",
                      "/api/v1/reservations/parking/advance",
                      Map.of(
                          "commandId", UUID.randomUUID().toString(),
                          "vehicleId", v2Id,
                          "parkingSpaceId", 18L,
                          "startTime", t0.plusMinutes(30).toString(),
                          "endTime", t0.plusHours(3).toString(),
                          "expectedResourceVersion", pRef.expectedResourceVersion(),
                          "expectedAllocationVersion", pRef.expectedAllocationVersion()),
                      csrf2)
                  .statusCode();
            });

    assertEquals(List.of(201, 409), statuses);
    assertEquals(1, db.count("select count(*) from resource_allocations where resource_type='PARKING_SPACE' and resource_id=18 and status='ACTIVE'"));
    assertEquals("Available", db.row("select status from parking_spaces where id=18").get("status"));

    // Verify PostgreSQL GiST exclusion constraint directly allows adjacent [t0, t0+2h) & [t0+2h, t0+4h)
    // and rejects overlapping ACTIVE intervals at the DB layer
    var w = db.row("select owner_user_id, start_time, end_time from resource_allocations where resource_type='PARKING_SPACE' and resource_id=18 and status='ACTIVE'");
    long otherOwner = ((Number) w.get("owner_user_id")).longValue() == 4L
        ? db.count("select id from users where email like 'conc-adv-%'")
        : 4L;
    var winStart = com.room209.semh.common.Db.time(w.get("start_time"));
    var winEnd = com.room209.semh.common.Db.time(w.get("end_time"));
    assertThrows(
        DataIntegrityViolationException.class,
        () ->
            db.jdbc.update(
                "insert into resource_allocations(hold_id,resource_type,resource_id,owner_user_id,allocation_mode,source_use_case,start_time,end_time,status) values (?,'PARKING_SPACE',18,?,'FUTURE','UC13',?,?,'ACTIVE')",
                UUID.randomUUID().toString(),
                otherOwner,
                winStart.plusMinutes(15),
                winEnd.plusMinutes(15)));
    assertEquals(
        1,
        db.jdbc.update(
            "insert into resource_allocations(hold_id,resource_type,resource_id,owner_user_id,allocation_mode,source_use_case,start_time,end_time,status) values (?,'PARKING_SPACE',18,?,'FUTURE','UC13',?,?,'ACTIVE')",
            UUID.randomUUID().toString(),
            otherOwner,
            winEnd,
            winEnd.plusHours(2)));
  }

  @Test
  void concurrentOverlappingChargingSchedulesYieldOneWinnerAndOne409Conflict() throws Exception {
    var o1 = loginAs("pev.demo@school.example");
    var o2 = registerAndLogin("conc-chg-" + UUID.randomUUID() + "@school.example", "PrivateEVOwner", "2410704");
    long v2Id = registerPrivateVehicle(o2, "PEV-CONC-2", "59X3-702.02");

    var csrf1 = csrf(o1);
    var csrf2 = csrf(o2);
    var v1Ref = ref("VEHICLE", 12L);
    var v2Ref = ref("VEHICLE", v2Id);
    var cpRef = ref("CHARGING_POINT", 1L); // CP-A01
    var t0 = OffsetDateTime.now(clock).plusHours(2).truncatedTo(ChronoUnit.MINUTES);
    var barrier = new CyclicBarrier(2);

    var statuses =
        raceTwo(
            () -> {
              barrier.await(10, TimeUnit.SECONDS);
              return http(
                      o1,
                      "POST",
                      "/api/v1/charging/schedules",
                      Map.of(
                          "commandId", UUID.randomUUID().toString(),
                          "vehicleId", 12L,
                          "hubId", 1L,
                          "chargingPointId", 1L,
                          "startTime", t0.toString(),
                          "endTime", t0.plusHours(2).toString(),
                          "versions",
                              List.of(
                                  Map.of(
                                      "resourceType", "VEHICLE",
                                      "resourceId", 12L,
                                      "expectedResourceVersion", v1Ref.expectedResourceVersion(),
                                      "expectedAllocationVersion", v1Ref.expectedAllocationVersion()),
                                  Map.of(
                                      "resourceType", "CHARGING_POINT",
                                      "resourceId", 1L,
                                      "expectedResourceVersion", cpRef.expectedResourceVersion(),
                                      "expectedAllocationVersion", cpRef.expectedAllocationVersion()))),
                      csrf1)
                  .statusCode();
            },
            () -> {
              barrier.await(10, TimeUnit.SECONDS);
              return http(
                      o2,
                      "POST",
                      "/api/v1/charging/schedules",
                      Map.of(
                          "commandId", UUID.randomUUID().toString(),
                          "vehicleId", v2Id,
                          "hubId", 1L,
                          "chargingPointId", 1L,
                          "startTime", t0.plusMinutes(30).toString(),
                          "endTime", t0.plusHours(3).toString(),
                          "versions",
                              List.of(
                                  Map.of(
                                      "resourceType", "VEHICLE",
                                      "resourceId", v2Id,
                                      "expectedResourceVersion", v2Ref.expectedResourceVersion(),
                                      "expectedAllocationVersion", v2Ref.expectedAllocationVersion()),
                                  Map.of(
                                      "resourceType", "CHARGING_POINT",
                                      "resourceId", 1L,
                                      "expectedResourceVersion", cpRef.expectedResourceVersion(),
                                      "expectedAllocationVersion", cpRef.expectedAllocationVersion()))),
                      csrf2)
                  .statusCode();
            });

    assertEquals(List.of(201, 409), statuses);
    assertEquals(1, db.count("select count(*) from charging_sessions where charging_point_id=1 and status='Scheduled'"));
    assertEquals(1, db.count("select count(*) from resource_allocations where resource_type='CHARGING_POINT' and resource_id=1 and status='ACTIVE'"));
  }

  @Test
  void staleResourceOrAllocationVersionsAreRejectedWith409AcrossAllocationEndpoints() throws Exception {
    var student = loginAs("student.demo@school.example");
    var owner = loginAs("pev.demo@school.example");

    // 1. UC06 vehicle reserve stale resourceVersion & allocationVersion
    var vRef = ref("VEHICLE", 2L);
    assertEquals(
        409,
        http(
                student,
                "POST",
                "/api/v1/reservations/vehicle",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleId", 2L,
                    "expectedResourceVersion", vRef.expectedResourceVersion() + 5,
                    "expectedAllocationVersion", vRef.expectedAllocationVersion()),
                csrf(student))
            .statusCode());
    assertEquals(
        409,
        http(
                student,
                "POST",
                "/api/v1/reservations/vehicle",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleId", 2L,
                    "expectedResourceVersion", vRef.expectedResourceVersion(),
                    "expectedAllocationVersion", vRef.expectedAllocationVersion() + 5),
                csrf(student))
            .statusCode());

    // 2. UC08 walk-in pickup then UC07 parking reserve stale versions
    assertEquals(
        201,
        http(
                student,
                "POST",
                "/api/v1/trips/pickup",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleCode", "E-025",
                    "expectedResourceVersion", vRef.expectedResourceVersion(),
                    "expectedAllocationVersion", vRef.expectedAllocationVersion()),
                csrf(student))
            .statusCode());
    var pRef = ref("PARKING_SPACE", 12L);
    assertEquals(
        409,
        http(
                student,
                "POST",
                "/api/v1/reservations/parking",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "parkingSpaceId", 12L,
                    "expectedResourceVersion", pRef.expectedResourceVersion() + 1,
                    "expectedAllocationVersion", pRef.expectedAllocationVersion()),
                csrf(student))
            .statusCode());
    assertEquals(
        409,
        http(
                student,
                "POST",
                "/api/v1/reservations/parking",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "parkingSpaceId", 12L,
                    "expectedResourceVersion", pRef.expectedResourceVersion(),
                    "expectedAllocationVersion", pRef.expectedAllocationVersion() + 1),
                csrf(student))
            .statusCode());

    // 3. UC13 advance parking stale versions
    var t0 = OffsetDateTime.now(clock).plusHours(2).truncatedTo(ChronoUnit.MINUTES);
    var advSpaceRef = ref("PARKING_SPACE", 18L);
    assertEquals(
        409,
        http(
                owner,
                "POST",
                "/api/v1/reservations/parking/advance",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleId", 12L,
                    "parkingSpaceId", 18L,
                    "startTime", t0.toString(),
                    "endTime", t0.plusHours(1).toString(),
                    "expectedResourceVersion", advSpaceRef.expectedResourceVersion() + 1,
                    "expectedAllocationVersion", advSpaceRef.expectedAllocationVersion()),
                csrf(owner))
            .statusCode());
    assertEquals(
        409,
        http(
                owner,
                "POST",
                "/api/v1/reservations/parking/advance",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleId", 12L,
                    "parkingSpaceId", 18L,
                    "startTime", t0.toString(),
                    "endTime", t0.plusHours(1).toString(),
                    "expectedResourceVersion", advSpaceRef.expectedResourceVersion(),
                    "expectedAllocationVersion", advSpaceRef.expectedAllocationVersion() + 1),
                csrf(owner))
            .statusCode());

    // 4. UC14 charging schedule stale versions
    var pevRef = ref("VEHICLE", 12L);
    var cpRef = ref("CHARGING_POINT", 1L);
    assertEquals(
        409,
        http(
                owner,
                "POST",
                "/api/v1/charging/schedules",
                Map.of(
                    "commandId", UUID.randomUUID().toString(),
                    "vehicleId", 12L,
                    "hubId", 1L,
                    "chargingPointId", 1L,
                    "startTime", t0.toString(),
                    "endTime", t0.plusHours(1).toString(),
                    "versions",
                        List.of(
                            Map.of(
                                "resourceType", "VEHICLE",
                                "resourceId", 12L,
                                "expectedResourceVersion", pevRef.expectedResourceVersion() + 1,
                                "expectedAllocationVersion", pevRef.expectedAllocationVersion()),
                            Map.of(
                                "resourceType", "CHARGING_POINT",
                                "resourceId", 1L,
                                "expectedResourceVersion", cpRef.expectedResourceVersion(),
                                "expectedAllocationVersion", cpRef.expectedAllocationVersion()))),
                csrf(owner))
            .statusCode());
  }

  @Test
  void concurrentDirectWalkInPickupYieldsOneWinnerAndOne409Conflict() throws Exception {
    var s1 = loginAs("student.demo@school.example");
    var s2 = registerAndLogin("conc-walk-" + UUID.randomUUID() + "@school.example", "Student", "2410705");

    var csrf1 = csrf(s1);
    var csrf2 = csrf(s2);
    var vRef = ref("VEHICLE", 2L);
    var barrier = new CyclicBarrier(2);

    var statuses =
        raceTwo(
            () -> {
              barrier.await(10, TimeUnit.SECONDS);
              HttpResponse<String> r =
                  http(
                      s1,
                      "POST",
                      "/api/v1/trips/pickup",
                      Map.of(
                          "commandId", UUID.randomUUID().toString(),
                          "vehicleCode", "E-025",
                          "expectedResourceVersion", vRef.expectedResourceVersion(),
                          "expectedAllocationVersion", vRef.expectedAllocationVersion()),
                      csrf1);
              return r.statusCode();
            },
            () -> {
              barrier.await(10, TimeUnit.SECONDS);
              HttpResponse<String> r =
                  http(
                      s2,
                      "POST",
                      "/api/v1/trips/pickup",
                      Map.of(
                          "commandId", UUID.randomUUID().toString(),
                          "vehicleCode", "E-025",
                          "expectedResourceVersion", vRef.expectedResourceVersion(),
                          "expectedAllocationVersion", vRef.expectedAllocationVersion()),
                      csrf2);
              return r.statusCode();
            });

    assertEquals(List.of(201, 409), statuses);
    assertEquals(1, db.count("select count(*) from trips where vehicle_id=2 and status='Active'"));
    assertEquals(1, db.count("select count(*) from resource_allocations where resource_type='VEHICLE' and resource_id=2 and status='CONSUMED'"));
    assertEquals("InUse", db.row("select status from vehicles where id=2").get("status"));
  }
}
