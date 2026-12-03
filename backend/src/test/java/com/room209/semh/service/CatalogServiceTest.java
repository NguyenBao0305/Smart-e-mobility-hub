package com.room209.semh.service;

import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.api.controller.CatalogController;
import com.room209.semh.integration.PostgresIntegrationTestSupport;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Integration tests for UC04 (Search Fleet & Plan Journey) and UC05 (Hub Availability & Vehicle
 * Detail) backed by embedded PostgreSQL 17 and {@link PostgresIntegrationTestSupport}.
 *
 * <p>Spec conflicts observed against Acceptance Baseline (Option 3A):
 * <ul>
 *   <li>[SPEC-CONFLICT] Freshness threshold: ch5_design_trace.tex L164/L230 states 120s, whereas
 *       ch2_requirements.tex L776/L2416, ch4_architecture.tex L191, application.yml L33, and
 *       CatalogController.java:52 use PT10M (10 minutes).
 *   <li>[SPEC-CONFLICT] VehicleView field naming: docs/backend/API_CONTRACT.md:103 specifies
 *       {@code dataQuality}, whereas CatalogController.VehicleView (L69-71) exposes
 *       {@code eligibilityReason}.
 *   <li>[SPEC-CONFLICT] Alternative destination hubs: ch5_design_trace.tex L186 mentions a 1.2 km
 *       radius filter and ch2_requirements.tex L834-835 specifies ascending distance sorting,
 *       whereas CatalogController.planJourney (L427-455) returns all active fallback hubs unsorted
 *       without a 1.2 km cap.
 * </ul>
 */
public class CatalogServiceTest extends PostgresIntegrationTestSupport {

  private HttpClient loginStudent() throws Exception {
    var c = client();
    login(c, "student.demo@school.example");
    return c;
  }

  private Map<String, Object> getJson(HttpClient c, String path) throws Exception {
    HttpResponse<String> res = http(c, "GET", path);
    assertEquals(200, res.statusCode(), path + " -> " + res.body());
    return json.object(res.body());
  }

  @SuppressWarnings("unchecked")
  private List<Map<String, Object>> items(Map<String, Object> body) {
    return (List<Map<String, Object>>) body.get("items");
  }

  @Test
  void unauthenticatedCatalogEndpointsRequireSession() throws Exception {
    var anon = client();
    assertEquals(401, http(anon, "GET", "/api/v1/catalog/search").statusCode());
    assertEquals(401, http(anon, "GET", "/api/v1/catalog/hubs").statusCode());
    assertEquals(401, http(anon, "GET", "/api/v1/catalog/hubs/1/availability").statusCode());
    assertEquals(401, http(anon, "GET", "/api/v1/catalog/vehicles/2/detail").statusCode());
    assertEquals(401, http(anon, "GET", "/api/v1/catalog/journey-plan").statusCode());
  }

  @Test
  void searchFiltersSharedAvailableActiveHubVehiclesAndRemainsReadOnly() throws Exception {
    var student = loginStudent();

    // Put HUB-D (id=4) into DECOMMISSIONED and verify its vehicles are excluded from search & hubs
    db.jdbc.update("update hubs set operational_status='DECOMMISSIONED' where id=4");

    long allocBefore = db.count("select count(*) from resource_allocations");
    long resBefore = db.count("select count(*) from reservations");
    long auditBefore = db.count("select count(*) from audit_logs");
    var rvBefore = db.row("select resource_version, allocation_version, last_telemetry_at from vehicles where id=2");

    var body = getJson(student, "/api/v1/catalog/search?size=50");
    var codes = items(body).stream().map(v -> v.get("code").toString()).collect(Collectors.toSet());

    // V2 seed: HUB-A (5 Available), HUB-B (3 Available), HUB-C (2 Available); HUB-D (3) excluded
    assertEquals(10, ((Number) body.get("totalElements")).intValue());
    assertTrue(codes.containsAll(Set.of("E-025", "E-027", "E-031", "E-045", "E-030", "E-023", "E-035", "E-042", "E-050", "E-019")));
    // Excludes PRIVATE (PEV-09), OutOfService (E-107), NOT_VERIFIED (E-NEW-01), DECOMMISSIONED hub (E-055, E-058, E-060)
    assertFalse(codes.contains("PEV-09"));
    assertFalse(codes.contains("E-107"));
    assertFalse(codes.contains("E-NEW-01"));
    assertFalse(codes.contains("E-055"));

    // Verify hubs list excludes DECOMMISSIONED HUB-D
    var hubsRes = http(student, "GET", "/api/v1/catalog/hubs");
    assertEquals(200, hubsRes.statusCode());
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> activeHubs = (List<Map<String, Object>>) json.read(hubsRes.body());
    assertEquals(3, activeHubs.size());
    assertTrue(activeHubs.stream().noneMatch(h -> "HUB-D".equals(h.get("code"))));
    assertEquals(404, http(student, "GET", "/api/v1/catalog/hubs/4/availability").statusCode());

    // Search must be strictly read-only
    assertEquals(allocBefore, db.count("select count(*) from resource_allocations"));
    assertEquals(resBefore, db.count("select count(*) from reservations"));
    assertEquals(auditBefore, db.count("select count(*) from audit_logs"));
    var rvAfter = db.row("select resource_version, allocation_version, last_telemetry_at from vehicles where id=2");
    assertEquals(rvBefore.get("resource_version"), rvAfter.get("resource_version"));
    assertEquals(rvBefore.get("allocation_version"), rvAfter.get("allocation_version"));
    assertEquals(rvBefore.get("last_telemetry_at"), rvAfter.get("last_telemetry_at"));
  }

  @Test
  void searchFiltersByHubTypeKeywordAndPagination() throws Exception {
    var student = loginStudent();

    var byHubAndType = getJson(student, "/api/v1/catalog/search?hubId=1&vehicleType=E_SCOOTER");
    assertEquals(1, ((Number) byHubAndType.get("totalElements")).intValue());
    assertEquals("E-031", items(byHubAndType).getFirst().get("code"));

    // Accent-insensitive keyword match against hub name ("Thư viện" -> "thu vien")
    var byKeyword = getJson(student, "/api/v1/catalog/search?keyword=thu%20vien");
    var codes = items(byKeyword).stream().map(v -> v.get("code").toString()).collect(Collectors.toSet());
    assertEquals(Set.of("E-050", "E-019"), codes);

    // Pagination slicing
    var page0 = getJson(student, "/api/v1/catalog/search?page=0&size=5");
    var page1 = getJson(student, "/api/v1/catalog/search?page=1&size=5");
    assertEquals(5, items(page0).size());
    assertEquals(5, items(page1).size());
    assertEquals(13, ((Number) page0.get("totalElements")).intValue());
    assertEquals(3, ((Number) page0.get("totalPages")).intValue());

    // Invalid pagination rejected with 400
    assertEquals(400, http(student, "GET", "/api/v1/catalog/search?page=-1&size=10").statusCode());
    assertEquals(400, http(student, "GET", "/api/v1/catalog/search?page=0&size=0").statusCode());
    assertEquals(400, http(student, "GET", "/api/v1/catalog/search?page=0&size=101").statusCode());
  }

  @Test
  void searchExcludesAvailableVehiclesBelow25PercentOrNullBattery() throws Exception {
    var student = loginStudent();
    // E-025 (id=2) battery=24 (<25%), E-027 (id=3) battery=null while status='Available' & VERIFIED
    db.jdbc.update("update vehicles set battery_level=24 where id=2");
    db.jdbc.update("update vehicles set battery_level=null where id=3");

    var body = getJson(student, "/api/v1/catalog/search?hubId=1&size=50");
    var codes = items(body).stream().map(v -> v.get("code").toString()).collect(Collectors.toSet());

    assertAll(
        () ->
            assertFalse(
                codes.contains("E-025"),
                "[APP-DEFECT] CatalogController.search (L281-306) does not filter out Available vehicle with battery < 25% (UC04 L769/L777, USE_CASE_MECHANICS L90-91)."),
        () ->
            assertFalse(
                codes.contains("E-027"),
                "[APP-DEFECT] CatalogController.search (L281-306) does not filter out Available vehicle with null battery (UC04 L769, USE_CASE_MECHANICS L23)."));
  }

  @Test
  void searchExcludesAvailableVehiclesWithCableConnectedNotVerifiedOrActiveHold() throws Exception {
    var student = loginStudent();
    db.jdbc.update("update vehicles set cable_connected=true where id=2");
    db.jdbc.update("update vehicles set readiness='NOT_VERIFIED' where id=3");
    db.jdbc.update("update vehicles set active_hold_id='hold-test-123' where id=4");

    var body = getJson(student, "/api/v1/catalog/search?hubId=1&size=50");
    var codes = items(body).stream().map(v -> v.get("code").toString()).collect(Collectors.toSet());

    assertAll(
        () ->
            assertFalse(
                codes.contains("E-025"),
                "[APP-DEFECT] CatalogController.search (L281-306) does not exclude cableConnected=true vehicles (UC04 L769, USE_CASE_MECHANICS L90)."),
        () ->
            assertFalse(
                codes.contains("E-027"),
                "[APP-DEFECT] CatalogController.search (L281-306) does not exclude readiness=NOT_VERIFIED when status=Available (UC04 L769, USE_CASE_MECHANICS L90)."),
        () ->
            assertFalse(
                codes.contains("E-031"),
                "[APP-DEFECT] CatalogController.search (L281-306) does not exclude activeHoldId!=null vehicles (USE_CASE_MECHANICS L90)."));
  }

  @Test
  void searchExcludesStaleTelemetryBeyondTenMinutes() throws Exception {
    var student = loginStudent();
    // Same scenario as tests/catalog-freshness-integration.ps1: age telemetry > PT10M
    db.jdbc.update("update vehicles set last_telemetry_at = now() - interval '1 hour' where id=2");

    var body = getJson(student, "/api/v1/catalog/search?keyword=E-025");
    assertEquals(
        0,
        items(body).size(),
        "[APP-DEFECT] CatalogController.search (L281-306) returns stale telemetry (> PT10M) vehicles instead of filtering them out (UC04 E1 L776, catalog-freshness-integration.ps1 L16-17).");
  }

  @Test
  void vehicleDetailFreshnessRespectsInjectedClockAdvancePastTenMinutes() throws Exception {
    var student = loginStudent();
    // Advance injected MutableClock > PT10M (605 seconds)
    clock.advance(605);

    var detail = getJson(student, "/api/v1/catalog/vehicles/2/detail");
    assertFalse(
        Boolean.TRUE.equals(detail.get("isPickupEligible")),
        "[APP-DEFECT] CatalogController.fresh (L479-483) calls OffsetDateTime.now() instead of OffsetDateTime.now(clock), ignoring injected Clock after clock.advance(605).");
    assertEquals("STALE_DATA", detail.get("eligibilityReason"));
  }

  @Test
  void vehicleDetailHandlesNullBatteryStaleDbTimestampAndVersionFields() throws Exception {
    var student = loginStudent();

    // E-NEW-01 (id=16) has battery_level=null, readiness=NOT_VERIFIED, status=OutOfService
    var unverified = getJson(student, "/api/v1/catalog/vehicles/16/detail");
    assertNull(unverified.get("batteryLevel"), "Unknown battery must remain null, never coerced to 0");
    assertFalse((Boolean) unverified.get("isPickupEligible"));
    assertEquals("VEHICLE_NOT_VERIFIED", unverified.get("eligibilityReason"));
    assertNotNull(unverified.get("resourceVersion"));
    assertNotNull(unverified.get("allocationVersion"));

    // Available + VERIFIED vehicle with null battery -> BATTERY_DATA_UNKNOWN, batteryLevel=null
    db.jdbc.update("update vehicles set battery_level=null where id=3");
    var nullBat = getJson(student, "/api/v1/catalog/vehicles/3/detail");
    assertNull(nullBat.get("batteryLevel"));
    assertFalse((Boolean) nullBat.get("isPickupEligible"));
    assertEquals("BATTERY_DATA_UNKNOWN", nullBat.get("eligibilityReason"));

    // Available + VERIFIED vehicle with DB timestamp aged > PT10M -> STALE_DATA
    db.jdbc.update("update vehicles set last_telemetry_at = ? where id=2", OffsetDateTime.now(clock).minusMinutes(15));
    var staleDetail = getJson(student, "/api/v1/catalog/vehicles/2/detail");
    assertFalse((Boolean) staleDetail.get("isPickupEligible"));
    assertEquals("STALE_DATA", staleDetail.get("eligibilityReason"));
    assertNotNull(staleDetail.get("observedAt"));

    assertEquals(404, http(student, "GET", "/api/v1/catalog/vehicles/999999/detail").statusCode());
  }

  @Test
  @SuppressWarnings("unchecked")
  void hubAvailabilityReportsVerifiedEmptySpacesAndChargingPoints() throws Exception {
    var student = loginStudent();
    // Mark one space OutOfService and one charging point Occupied/cableConnected
    db.jdbc.update("update parking_spaces set status='OutOfService' where code='P-A08'");
    db.jdbc.update("update charging_points set cable_connected=true, status='Occupied' where code='CP-A04'");

    var avail = getJson(student, "/api/v1/catalog/hubs/1/availability");
    assertNotNull(avail.get("snapshotAt"));
    var hub = (Map<String, Object>) avail.get("hub");
    assertEquals("HUB-A", hub.get("code"));

    var spaceCodes =
        ((List<Map<String, Object>>) avail.get("availableParkingSpaces"))
            .stream().map(s -> s.get("code").toString()).collect(Collectors.toSet());
    assertEquals(Set.of("P-A06", "P-A07"), spaceCodes);

    var cpCodes =
        ((List<Map<String, Object>>) avail.get("availableChargingPoints"))
            .stream().map(c -> c.get("code").toString()).collect(Collectors.toSet());
    // Excludes CP-NEW-01 (NOT_VERIFIED / OutOfService) and CP-A04 (Occupied / cableConnected)
    assertEquals(Set.of("CP-A01", "CP-A02", "CP-A03"), cpCodes);
  }

  @Test
  @SuppressWarnings("unchecked")
  void journeyPlanComputesHaversineDistanceBestVehicleAndFallbackHubs() throws Exception {
    var student = loginStudent();

    // HUB-A (10.8824, 106.7825) -> HUB-B (10.8700, 106.8030)
    double expectedKm =
        Math.round(CatalogController.calculateDistanceKm(10.8824, 106.7825, 10.8700, 106.8030) * 100.0) / 100.0;
    int expectedMin = (int) Math.max(3, Math.ceil((expectedKm / 18.0) * 60.0) + 2);

    var plan = getJson(student, "/api/v1/catalog/journey-plan?originHubId=1&destHubId=2");
    assertEquals("OK", plan.get("status"));
    assertEquals(expectedKm, ((Number) plan.get("tripDistanceKm")).doubleValue(), 0.001);
    assertEquals(expectedMin, ((Number) plan.get("estimatedMinutes")).intValue());

    // Best vehicle at HUB-A is E-027 (battery 90%)
    var best = (Map<String, Object>) plan.get("recommendedVehicle");
    assertEquals("E-027", best.get("code"));
    assertEquals(90, ((Number) best.get("batteryLevel")).intValue());

    // Coordinate projection selects nearest hub (near HUB-C 10.8705, 106.7950 -> HUB-D 10.8753, 106.8006)
    var geoPlan = getJson(student, "/api/v1/catalog/journey-plan?originLat=10.8706&originLng=106.7951&destLat=10.8754&destLng=106.8007");
    assertEquals("HUB-C", ((Map<String, Object>) geoPlan.get("originHub")).get("code"));
    assertEquals("HUB-D", ((Map<String, Object>) geoPlan.get("destinationHub")).get("code"));
    assertNotNull(((Map<String, Object>) geoPlan.get("originHub")).get("distanceMeters"));
    assertNotNull(((Map<String, Object>) geoPlan.get("destinationHub")).get("distanceMeters"));

    // Fallback when origin has no eligible vehicles -> NO_VEHICLE_AT_ORIGIN
    db.jdbc.update("update vehicles set battery_level=20 where current_hub_id=1 and status='Available'");
    var noVehPlan = getJson(student, "/api/v1/catalog/journey-plan?originHubId=1&destHubId=2");
    assertEquals("NO_VEHICLE_AT_ORIGIN", noVehPlan.get("status"));
    assertNull(noVehPlan.get("recommendedVehicle"));
    var altOrigins = (List<Map<String, Object>>) noVehPlan.get("alternativeOriginHubs");
    assertFalse(altOrigins.isEmpty());
    assertTrue(altOrigins.stream().allMatch(h -> ((Number) h.get("availableVehicles")).intValue() > 0));

    // Restore HUB-A vehicles, make HUB-B have 0 available spaces -> NO_PARKING_AT_DESTINATION
    db.jdbc.update("update vehicles set battery_level=85 where current_hub_id=1 and readiness='VERIFIED'");
    db.jdbc.update("update parking_spaces set status='Occupied' where hub_id=2 and status='Available'");
    var noParkPlan = getJson(student, "/api/v1/catalog/journey-plan?originHubId=1&destHubId=2");
    assertEquals("NO_PARKING_AT_DESTINATION", noParkPlan.get("status"));
    var altDests = (List<Map<String, Object>>) noParkPlan.get("alternativeDestinationHubs");
    assertFalse(altDests.isEmpty());
    assertTrue(altDests.stream().allMatch(h -> ((Number) h.get("availableParkingSpaces")).intValue() > 0));
  }
}
