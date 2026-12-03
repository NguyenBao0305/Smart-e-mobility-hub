package com.room209.semh.service;

import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.api.dto.monitoring.MonitoringResponse;
import com.room209.semh.common.Db;
import com.room209.semh.integration.PostgresIntegrationTestSupport;
import com.room209.semh.scheduler.AlertEvaluationJob;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Integration tests for UC15-UC17 and NIR-01 covering {@link MonitoringService}, {@link
 * AlertService}, and {@link AlertEvaluationJob}.
 *
 * <p>[SPEC-CONFLICT] Alert threshold and categories:
 * - {@code ch2_requirements.tex:1737-1749} (UC-17 prose table) mentions >= 80% / < 70% auto-resolve
 *   and HIGH_OCCUPANCY / LOW_INVENTORY / GRID_OVERLOAD;
 * - {@code USE_CASE_MECHANICS.md:332} mentions default 50%;
 * - {@code ch2_requirements.tex:2409} (NIR-01), {@code ch5_design_trace.tex:666},
 *   {@code BACKEND_DESIGN.md:133}, {@code V2__seed_demo_data.sql:21}, and {@link AlertService}
 *   use {@code capacity_threshold_percent = 85} on {@code PARKING} and {@code CHARGING} only.
 */
class MonitoringServiceTest extends PostgresIntegrationTestSupport {

  @Autowired MonitoringService monitoring;
  @Autowired AlertService alerts;

  private AlertEvaluationJob alertJob() {
    return new AlertEvaluationJob(alerts);
  }

  private void occupyHubASpacesTo(int targetOccupied) {
    new TransactionTemplate(manager)
        .executeWithoutResult(
            tx -> {
              var now = OffsetDateTime.now(clock);
              long current =
                  db.count(
                      "select count(*) from parking_spaces where hub_id=1 and status='Occupied'");
              var availableSpaces =
                  db.rows(
                      "select id from parking_spaces where hub_id=1 and status='Available' order by"
                          + " id");
              var donorVehicles =
                  db.rows(
                      "select id, current_parking_space_id from vehicles where current_hub_id<>1"
                          + " and ownership_type='SHARED' and current_parking_space_id is not null"
                          + " order by id");
              int needed = (int) (targetOccupied - current);
              assertTrue(
                  needed >= 0 && availableSpaces.size() >= needed && donorVehicles.size() >= needed,
                  "Test setup expected enough donor vehicles/spaces");
              for (int i = 0; i < needed; i++) {
                long spaceId = Db.id(availableSpaces.get(i), "id");
                long vehicleId = Db.id(donorVehicles.get(i), "id");
                long oldSpaceId = Db.id(donorVehicles.get(i), "current_parking_space_id");
                db.jdbc.update(
                    "update parking_spaces set status='Available',last_updated_at=? where id=?",
                    now,
                    oldSpaceId);
                db.jdbc.update(
                    "update vehicles set current_hub_id=1,current_parking_space_id=? where id=?",
                    spaceId,
                    vehicleId);
                db.jdbc.update(
                    "update parking_spaces set status='Occupied',last_updated_at=? where id=?",
                    now,
                    spaceId);
              }
            });
  }

  @Test
  @DisplayName("UC15: Separate parking (Occupied only) vs charging (Reserved + Occupied) occupancy formulas")
  void separatesParkingAndChargingOccupancyFormulasAndReservedCount() {
    var now = OffsetDateTime.now(clock);
    // Reserve one Available parking space at HUB-A (P-A06, id=6); must NOT raise Occupied count
    db.jdbc.update(
        "update parking_spaces set status='Reserved',last_updated_at=? where id=6", now);
    // Create a dummy Queued->Scheduled session to reserve CP-A01 (id=1) and set CP-A02 (id=2) Occupied
    long sid =
        db.jdbc.queryForObject(
            "insert into charging_sessions(code,vehicle_id,hub_id,request_source,status,queued_at)"
                + " values('CS-MON-1',2,1,'AUTO_POST_RETURN','Queued',?) returning id",
            Long.class,
            now);
    db.jdbc.update(
        "update charging_points set status='Reserved',held_session_id=?,port_ready_at=?,last_telemetry_at=?"
            + " where id=1",
        sid,
        now,
        now);
    db.jdbc.update(
        "update charging_points set status='Occupied',cable_connected=true,connected_vehicle_id=3,current_power_kw=7.50,last_telemetry_at=?"
            + " where id=2",
        now);

    MonitoringResponse overview = monitoring.overview(1L);
    var hubA = overview.hubs().getFirst();
    // Parking: 5 Occupied out of 8 VERIFIED usable (Reserved space 6 is counted separately)
    assertEquals(5, hubA.parking().occupied());
    assertEquals(8, hubA.parking().usable());
    assertEquals(1, hubA.reservedParkingCount());
    assertEquals(0, new BigDecimal("62.5").compareTo(hubA.parking().percent()));
    assertEquals("VALID", hubA.parking().quality());

    // Charging: Reserved (1) + Occupied (1) = 2 out of 4 VERIFIED usable (CP-NEW-01 excluded)
    assertEquals(2, hubA.charging().occupied());
    assertEquals(4, hubA.charging().usable());
    assertEquals(0, new BigDecimal("50").compareTo(hubA.charging().percent()));
    assertEquals(1, hubA.unavailableChargingCount());
    assertEquals(0, new BigDecimal("7.50").compareTo(hubA.powerKw()));
  }

  @Test
  @DisplayName("UC15: OutOfService and NOT_VERIFIED excluded; DECOMMISSIONED hub and stale telemetry nullify metrics")
  void excludesOutOfServiceAndNullifiesPowerAndMetricsOnInvalidQuality() {
    var now = OffsetDateTime.now(clock);
    // HUB-A has 4 VERIFIED points + 1 NOT_VERIFIED (CP-NEW-01). Mark 2 verified points OutOfService.
    db.jdbc.update(
        "update charging_points set status='OutOfService',last_telemetry_at=? where id in (1,2)",
        now);
    db.jdbc.update(
        "update charging_points set status='Occupied',cable_connected=true,connected_vehicle_id=2,current_power_kw=10.50,last_telemetry_at=?"
            + " where id=3",
        now);
    // OutOfService space P-A08 (id=8) must be excluded from both numerator and denominator -> 5/7
    db.jdbc.update(
        "update parking_spaces set status='OutOfService',last_updated_at=? where id=8", now);

    var hubA = monitoring.overview(1L).hubs().getFirst();
    assertEquals(5, hubA.parking().occupied());
    assertEquals(7, hubA.parking().usable());
    assertEquals(1, hubA.unavailableParkingCount());
    assertEquals(1, hubA.charging().occupied());
    assertEquals(2, hubA.charging().usable());
    assertEquals(3, hubA.unavailableChargingCount());
    assertEquals(0, new BigDecimal("50").compareTo(hubA.charging().percent()));
    assertEquals(0, new BigDecimal("10.50").compareTo(hubA.powerKw()));

    // Stale charging telemetry (>10m) must turn charging percent AND powerKw to null (never 0)
    db.jdbc.update(
        "update charging_points set last_telemetry_at=? where id=3", now.minusMinutes(11));
    var staleHubA = monitoring.overview(1L).hubs().getFirst();
    assertNull(staleHubA.charging().percent());
    assertEquals("STALE_DATA", staleHubA.charging().reason());
    assertEquals("STALE_DATA", staleHubA.charging().quality());
    assertNull(staleHubA.powerKw());

    // DECOMMISSIONED hub yields NO_USABLE_CAPACITY
    db.jdbc.update("update hubs set operational_status='DECOMMISSIONED' where id=2");
    var hubB = monitoring.overview(2L).hubs().getFirst();
    assertNull(hubB.parking().percent());
    assertEquals("NO_USABLE_CAPACITY", hubB.parking().reason());
    assertNull(hubB.charging().percent());
    assertEquals("NO_USABLE_CAPACITY", hubB.charging().reason());
  }

  @Test
  @DisplayName("UC16: Hub resources exposes ConnectedIdle (Occupied with power=0) distinct from Available")
  void hubResourcesExposesConnectedIdleAndDataQuality() throws Exception {
    var now = OffsetDateTime.now(clock);
    long sid =
        db.jdbc.queryForObject(
            "insert into"
                + " charging_sessions(code,vehicle_id,hub_id,charging_point_id,request_source,status,scheduled_start_time,scheduled_end_time,queued_at)"
                + " values('CS-MON-RES',2,1,1,'AUTO_POST_RETURN','Paused',?,?,?) returning id",
            Long.class,
            now,
            now.plusMinutes(30),
            now);
    db.jdbc.update(
        "update charging_points set status='Occupied',cable_connected=true,connected_vehicle_id=2,held_session_id=?,current_power_kw=0,last_telemetry_at=?"
            + " where id=1",
        sid,
        now);

    var resources = monitoring.resources(1L);
    Map<String, Object> point1 =
        resources.chargingPoints().stream()
            .filter(p -> Db.id(p, "id") == 1L)
            .findFirst()
            .orElseThrow();
    assertEquals("Occupied", point1.get("status"));
    assertEquals(Boolean.TRUE, point1.get("cableConnected"));
    assertEquals(0, new BigDecimal(point1.get("currentPowerKw").toString()).signum());
    assertEquals(sid, ((Number) point1.get("heldSessionId")).longValue());
    assertEquals("VALID", point1.get("dataQuality"));

    var opClient = client();
    login(opClient, "operator.demo@school.example");
    var httpResp = http(opClient, "GET", "/api/v1/occ/monitoring/hubs/1/resources");
    assertEquals(200, httpResp.statusCode(), httpResp.body());
    assertTrue(httpResp.body().contains("CP-A01"));
  }

  @Test
  @DisplayName("UC17/NIR-01: GET /api/v1/occ/alerts is strictly read-only and enforces RBAC")
  void getAlertsEndpointIsReadOnlyAndEnforcesOperatorRole() throws Exception {
    occupyHubASpacesTo(7); // 7/8 = 87.5% >= 85%, but evaluate() has NOT run yet

    var anon = client();
    assertEquals(401, http(anon, "GET", "/api/v1/occ/alerts").statusCode());

    var student = client();
    login(student, "student.demo@school.example");
    assertEquals(403, http(student, "GET", "/api/v1/occ/alerts").statusCode());

    var op = client();
    login(op, "operator.demo@school.example");
    var resp = http(op, "GET", "/api/v1/occ/alerts?hubId=1&status=OPEN");
    assertEquals(200, resp.statusCode(), resp.body());
    Map<String, Object> body = json.object(resp.body());
    assertEquals(0, ((Number) body.get("totalElements")).intValue());
    assertEquals(0, db.count("select count(*) from operational_alerts"));
  }

  @Test
  @DisplayName("UC17/NIR-01: AlertService fires at exact >=85%, deduplicates OPEN per (hub, category), and resolves below threshold")
  void alertEvaluateFiresAtThresholdDeduplicatesResolvesAndReopens() {
    var now = OffsetDateTime.now(clock);
    // Create a clean hub with 20 parking spaces to verify exact 84% vs 85% boundary
    long hubId =
        db.jdbc.queryForObject(
            "insert into hubs(code,name,location,parking_capacity,max_power_limit_kw,operational_status,last_telemetry_at)"
                + " values('HUB-BOUNDARY','Boundary Hub','Campus',20,60.00,'ACTIVE',?) returning id",
            Long.class,
            now);
    List<Long> spaceIds = new java.util.ArrayList<>();
    for (int i = 1; i <= 20; i++) {
      String status = i <= 16 ? "Occupied" : "Available"; // 16/20 = 80%
      long spaceId =
          db.jdbc.queryForObject(
              "insert into parking_spaces(code,hub_id,status,readiness,telemetry_source,last_updated_at)"
                  + " values(?,?,?,'VERIFIED','SIMULATED',?) returning id",
              Long.class,
              "P-BND-" + i,
              hubId,
              status,
              now);
      spaceIds.add(spaceId);
      if (i <= 16) {
        db.jdbc.update(
            "insert into vehicles(code,vehicle_type_id,current_hub_id,current_parking_space_id,ownership_type,status,readiness,battery_level,last_telemetry_at)"
                + " values(?,1,?,?,'SHARED','Available','VERIFIED',80,?)",
            "V-BND-" + i + "-" + UUID.randomUUID().toString().substring(0, 6),
            hubId,
            spaceId,
            now);
      }
    }

    // 16/20 = 80% < 85% -> no alert
    alerts.evaluate();
    assertEquals(
        0, db.count("select count(*) from operational_alerts where hub_id=?", hubId));

    // 17/20 = 85.00% >= 85% -> fires OPEN alert
    long space17 = spaceIds.get(16);
    db.jdbc.update("update parking_spaces set status='Occupied' where id=?", space17);
    db.jdbc.update(
        "insert into vehicles(code,vehicle_type_id,current_hub_id,current_parking_space_id,ownership_type,status,readiness,battery_level,last_telemetry_at)"
            + " values(?,1,?,?,'SHARED','Available','VERIFIED',80,?)",
        "V-BND-17",
        hubId,
        space17,
        now);

    alertJob().evaluate();
    alerts.evaluate();
    assertEquals(
        1,
        db.count(
            "select count(*) from operational_alerts where hub_id=? and resource_category='PARKING'"
                + " and status='OPEN'",
            hubId));
    var opened =
        db.row(
            "select * from operational_alerts where hub_id=? and resource_category='PARKING'",
            hubId);
    assertEquals(0, new BigDecimal("85.00").compareTo(Db.decimal(opened, "occupancy_percent")));
    assertEquals("CURRENT", opened.get("evaluation_mode"));
    assertEquals(Boolean.FALSE, opened.get("is_fallback"));

    // Increase to 18/20 = 90%: updates percent in place without duplicating OPEN row
    long space18 = spaceIds.get(17);
    db.jdbc.update("update parking_spaces set status='Occupied' where id=?", space18);
    db.jdbc.update(
        "insert into vehicles(code,vehicle_type_id,current_hub_id,current_parking_space_id,ownership_type,status,readiness,battery_level,last_telemetry_at)"
            + " values(?,1,?,?,'SHARED','Available','VERIFIED',80,?)",
        "V-BND-18",
        hubId,
        space18,
        now);
    alerts.evaluate();
    assertEquals(
        1,
        db.count(
            "select count(*) from operational_alerts where hub_id=? and resource_category='PARKING'"
                + " and status='OPEN'",
            hubId));
    assertEquals(
        0,
        new BigDecimal("90.00")
            .compareTo(
                Db.decimal(
                    db.row(
                        "select occupancy_percent from operational_alerts where hub_id=? and"
                            + " status='OPEN'",
                        hubId),
                    "occupancy_percent")));

    // CHARGING alert at same hub is tracked independently by (hub_id, resource_category)
    long sid =
        db.jdbc.queryForObject(
            "insert into"
                + " charging_sessions(code,vehicle_id,hub_id,charging_point_id,request_source,status,scheduled_start_time,scheduled_end_time,queued_at)"
                + " values('CS-MON-CH',2,1,1,'AUTO_POST_RETURN','Active',?,?,?) returning id",
            Long.class,
            now,
            now.plusMinutes(30),
            now);
    db.jdbc.update(
        "update charging_points set status='Occupied',cable_connected=true,held_session_id=?,last_telemetry_at=?"
            + " where id in (1,2,3,4)",
        sid,
        now);
    occupyHubASpacesTo(7);
    alerts.evaluate();
    assertEquals(
        1,
        db.count(
            "select count(*) from operational_alerts where hub_id=1 and resource_category='PARKING'"
                + " and status='OPEN'"));
    assertEquals(
        1,
        db.count(
            "select count(*) from operational_alerts where hub_id=1 and resource_category='CHARGING'"
                + " and status='OPEN'"));

    // MovingAverageForecast falls back to CURRENT with is_fallback=true
    db.jdbc.update(
        "update system_configs set forecasting_strategy='MovingAverageForecast' where id=1");
    alerts.evaluate();
    var fallbackAlert =
        db.row(
            "select * from operational_alerts where hub_id=1 and resource_category='CHARGING'"
                + " and status='OPEN'");
    assertEquals("CURRENT", fallbackAlert.get("evaluation_mode"));
    assertEquals(Boolean.TRUE, fallbackAlert.get("is_fallback"));

    // Drop boundary hub below 85% (remove vehicles from spaces 17 and 18 -> 16/20 = 80%) -> RESOLVED
    db.jdbc.update("delete from vehicles where code in ('V-BND-17','V-BND-18')");
    db.jdbc.update(
        "update parking_spaces set status='Available',last_updated_at=? where id in (?,?)",
        now,
        space17,
        space18);
    alerts.evaluate();
    assertEquals(
        0,
        db.count(
            "select count(*) from operational_alerts where hub_id=? and status='OPEN'", hubId));
    assertEquals(
        1,
        db.count(
            "select count(*) from operational_alerts where hub_id=? and status='RESOLVED'", hubId));
  }

  @Test
  @DisplayName("UC17/NIR-01: OPEN alerts do NOT resolve on STALE_DATA, INCONSISTENT_DATA, MISSING_DATA, or NO_USABLE_CAPACITY")
  void openAlertsDoNotResolveOnInvalidDataQualityOrZeroCapacity() {
    occupyHubASpacesTo(7); // 7/8 = 87.5% -> OPEN
    alerts.evaluate();
    assertEquals(
        1,
        db.count(
            "select count(*) from operational_alerts where hub_id=1 and resource_category='PARKING'"
                + " and status='OPEN'"));

    // 1. STALE_DATA
    db.jdbc.update(
        "update parking_spaces set last_updated_at=? where hub_id=1",
        OffsetDateTime.now(clock).minusMinutes(15));
    alerts.evaluate();
    assertEquals("STALE_DATA", monitoring.overview(1L).hubs().getFirst().parking().reason());
    assertEquals(
        1,
        db.count(
            "select count(*) from operational_alerts where hub_id=1 and resource_category='PARKING'"
                + " and status='OPEN'"));

    // 2. MISSING_DATA
    db.jdbc.update("update parking_spaces set last_updated_at=null where id=1");
    alerts.evaluate();
    assertEquals("MISSING_DATA", monitoring.overview(1L).hubs().getFirst().parking().reason());
    assertEquals(
        1,
        db.count(
            "select count(*) from operational_alerts where hub_id=1 and resource_category='PARKING'"
                + " and status='OPEN'"));

    // 3. INCONSISTENT_DATA (space 1 marked Available while vehicle 2 still references it)
    var now = OffsetDateTime.now(clock);
    db.jdbc.update("update parking_spaces set last_updated_at=? where hub_id=1", now);
    db.jdbc.update("update parking_spaces set status='Available' where id=1");
    alerts.evaluate();
    assertEquals("INCONSISTENT_DATA", monitoring.overview(1L).hubs().getFirst().parking().reason());
    assertEquals(
        1,
        db.count(
            "select count(*) from operational_alerts where hub_id=1 and resource_category='PARKING'"
                + " and status='OPEN'"));

    // 4. NO_USABLE_CAPACITY (all spaces OutOfService)
    db.jdbc.update("update parking_spaces set status='OutOfService' where hub_id=1");
    alerts.evaluate();
    assertEquals(
        "NO_USABLE_CAPACITY", monitoring.overview(1L).hubs().getFirst().parking().reason());
    assertEquals(
        1,
        db.count(
            "select count(*) from operational_alerts where hub_id=1 and resource_category='PARKING'"
                + " and status='OPEN'"));
  }
}
