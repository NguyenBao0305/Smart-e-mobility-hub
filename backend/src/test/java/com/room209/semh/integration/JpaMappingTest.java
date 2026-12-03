package com.room209.semh.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.common.enums.*;
import com.room209.semh.domain.entity.*;
import com.room209.semh.domain.repository.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class JpaMappingTest extends PostgresIntegrationTestSupport {

  @Autowired private UserRepository users;
  @Autowired private UserSessionRepository userSessions;
  @Autowired private HubRepository hubs;
  @Autowired private VehicleTypeRepository vehicleTypes;
  @Autowired private ParkingSpaceRepository parkingSpaces;
  @Autowired private VehicleRepository vehicles;
  @Autowired private ChargingPointRepository chargingPoints;
  @Autowired private ResourceAllocationRepository allocations;
  @Autowired private ReservationRepository reservations;
  @Autowired private TripRepository trips;
  @Autowired private ChargingSessionRepository chargingSessions;
  @Autowired private IncidentRepository incidents;
  @Autowired private OperationalAlertRepository alerts;
  @Autowired private DispatchOrderRepository dispatchOrders;
  @Autowired private SimulationRunRepository simulationRuns;
  @Autowired private SimulationRecommendationRepository simulationRecommendations;
  @Autowired private TelemetryEventRepository telemetryEvents;
  @Autowired private SystemConfigRepository systemConfigs;
  @Autowired private AuditLogRepository auditLogs;
  @Autowired private ProcessedCommandRepository processedCommands;

  @Test
  void hibernateValidateCoversAll21JpaEntities() {
    var managedEntities = entities.getMetamodel().getEntities();
    assertEquals(21, managedEntities.size(), "Expected 21 @Entity types per ch4_architecture.tex");

    List<String> entityNames =
        List.of(
            "AuditLog",
            "ChargingPoint",
            "ChargingSession",
            "DispatchOrder",
            "DispatchOrderItem",
            "Hub",
            "Incident",
            "OperationalAlert",
            "ParkingSpace",
            "ProcessedCommand",
            "Reservation",
            "ResourceAllocation",
            "SimulationRecommendation",
            "SimulationRun",
            "SystemConfig",
            "TelemetryEvent",
            "Trip",
            "User",
            "UserSession",
            "Vehicle",
            "VehicleType");

    for (String entityName : entityNames) {
      Long count =
          entities
              .createQuery("select count(e) from " + entityName + " e", Long.class)
              .getSingleResult();
      assertNotNull(count, "JPQL count failed for " + entityName);
    }
  }

  @Test
  void roundTripCoreEntitiesEnumsJsonbTimestamptzAndDerivedQueries() {
    OffsetDateTime fixedTime =
        OffsetDateTime.of(2026, 11, 29, 9, 15, 30, 123_456_000, ZoneOffset.UTC);

    new TransactionTemplate(manager)
        .executeWithoutResult(
            tx -> {
              // 1. User & UserSession bulk revoke
              User owner = users.findByEmailIgnoreCase("pev.demo@school.example").orElseThrow();
              User operator =
                  users.findByEmailIgnoreCase("operator.demo@school.example").orElseThrow();
              assertEquals(UserRole.PrivateEVOwner, owner.getRole());

              UserSession session = new UserSession();
              session.setSessionId("sess-jpa-" + System.nanoTime());
              session.setUser(owner);
              session.setExpiresAt(fixedTime.plusHours(24));
              session = userSessions.saveAndFlush(session);

              int revoked = userSessions.revokeAllActiveSessionsByUserId(owner.getId(), fixedTime);
              assertEquals(1, revoked);
              entities.clear();
              UserSession reloadedSession =
                  userSessions.findById(session.getSessionId()).orElseThrow();
              assertTrue(reloadedSession.isRevoked());
              assertEquals(
                  fixedTime.truncatedTo(ChronoUnit.MICROS).toInstant(),
                  reloadedSession.getRevokedAt().toInstant());

              // Re-fetch managed refs after entities.clear()
              owner = users.findByEmailIgnoreCase("pev.demo@school.example").orElseThrow();
              operator = users.findByEmailIgnoreCase("operator.demo@school.example").orElseThrow();

              // 2. Infrastructure + @Version update
              Hub hubC = hubs.findByCodeIgnoreCase("HUB-C").orElseThrow();
              VehicleType scooterType = vehicleTypes.findByCodeIgnoreCase("E_SCOOTER").orElseThrow();
              Long initialHubVersion = hubC.getVersion();
              hubC.setName("Trạm C — Đã kiểm thử JPA");
              hubC = hubs.saveAndFlush(hubC);
              assertEquals(initialHubVersion + 1, hubC.getVersion());

              Vehicle pev = new Vehicle();
              pev.setCode("PEV-JPA-01");
              pev.setLicensePlate("59X3-888.88");
              pev.setVehicleType(scooterType);
              pev.setOwnerUser(owner);
              pev.setOwnershipType(OwnershipType.PRIVATE);
              pev.setStatus(VehicleStatus.Available);
              pev.setReadiness(ResourceReadiness.VERIFIED);
              pev.setBatteryLevel(77);
              pev.setLastTelemetryAt(fixedTime);
              pev = vehicles.saveAndFlush(pev);

              // 3. ResourceAllocation overlap query + Reservation + ChargingSession
              ChargingPoint cpC01 = chargingPoints.findByCodeIgnoreCase("CP-C01").orElseThrow();
              OffsetDateTime slotStart = fixedTime.plusHours(2);
              OffsetDateTime slotEnd = fixedTime.plusHours(3);

              ResourceAllocation cpAlloc = new ResourceAllocation();
              cpAlloc.setHoldId("hold-jpa-" + System.nanoTime());
              cpAlloc.setResourceType(AllocatableResourceType.CHARGING_POINT);
              cpAlloc.setResourceId(cpC01.getId());
              cpAlloc.setOwnerUser(owner);
              cpAlloc.setAllocationMode(AllocationMode.FUTURE);
              cpAlloc.setSourceUseCase("UC14");
              cpAlloc.setStartTime(slotStart);
              cpAlloc.setEndTime(slotEnd);
              cpAlloc = allocations.saveAndFlush(cpAlloc);

              assertEquals(
                  1,
                  allocations
                      .findOverlappingActiveAllocations(
                          AllocatableResourceType.CHARGING_POINT,
                          cpC01.getId(),
                          slotStart.plusMinutes(15),
                          slotEnd.plusMinutes(15))
                      .size());
              assertEquals(
                  0,
                  allocations
                      .findOverlappingActiveAllocations(
                          AllocatableResourceType.CHARGING_POINT,
                          cpC01.getId(),
                          slotEnd,
                          slotEnd.plusHours(1))
                      .size(),
                  "Adjacent [start,end) window must not overlap");

              ChargingSession cs = new ChargingSession();
              cs.setCode("CS-JPA-01");
              cs.setVehicle(pev);
              cs.setUser(owner);
              cs.setHub(hubC);
              cs.setChargingPoint(cpC01);
              cs.setAllocation(cpAlloc);
              cs.setRequestSource(ChargingRequestSource.PRIVATE_ADVANCE);
              cs.setStatus(ChargingSessionStatus.Scheduled);
              cs.setBatteryAtRequest(77);
              cs.setUrgencyFactor(new BigDecimal("0.40"));
              cs.setPriorityScore(new BigDecimal("0.3150"));
              cs.setScheduledStartTime(slotStart);
              cs.setScheduledEndTime(slotEnd);
              cs = chargingSessions.saveAndFlush(cs);

              // 4. SimulationRun, SimulationRecommendation (JSONB + Enum + @Version)
              SimulationRun simRun = new SimulationRun();
              simRun.setRunCode("RUN-JPA-01");
              simRun.setScenarioCode("DEMAND_SURGE");
              simRun.setScenarioName("JPA Round-trip");
              simRun.setOperator(operator);
              simRun.setStatus(SimulationRunStatus.COMPLETED);
              simRun.setRandomSeed(12345L);
              simRun.setBaseConfigVersion(1L);
              simRun.setParametersJson("{\"duration\":30}");
              simRun.setTimelineSnapshotsJson("{\"source\":\"WHAT_IF\",\"timeline\":[]}");
              simRun.setStartedAt(fixedTime);
              simRun.setCompletedAt(fixedTime.plusSeconds(1));
              simRun = simulationRuns.saveAndFlush(simRun);

              SimulationRecommendation rec = new SimulationRecommendation();
              rec.setCode("KN-JPA-01");
              rec.setRun(simRun);
              rec.setRecommendationType(RecommendationType.SMART_CHARGING);
              rec.setPriorityLevel(RecommendationPriority.HIGH);
              rec.setTitle("Test recommendation");
              rec.setActionPayload("{\"sessionId\":1}");
              rec.setStatus(RecommendationStatus.PENDING);
              rec = simulationRecommendations.saveAndFlush(rec);

              // 5. TelemetryEvent + Incident + OperationalAlert + AuditLog + ProcessedCommand (JSONB)
              TelemetryEvent evt = new TelemetryEvent();
              evt.setEventId("evt-jpa-" + System.nanoTime());
              evt.setDeviceType(TelemetryDeviceType.VEHICLE);
              evt.setDeviceCode(pev.getCode());
              evt.setEventType("BATTERY_UPDATE");
              evt.setSource(TelemetrySource.IOT);
              evt.setOccurredAt(fixedTime);
              evt.setProcessingStatus(TelemetryProcessingStatus.APPLIED);
              evt.setPayload("{\"batteryLevel\":77}");
              evt.setProcessedAt(fixedTime);
              evt = telemetryEvents.saveAndFlush(evt);

              Incident inc = new Incident();
              inc.setCode("INC-JPA-01");
              inc.setHub(hubC);
              inc.setVehicle(pev);
              inc.setDeviceType(IncidentDeviceType.VEHICLE);
              inc.setErrorCode("TEST_ERR");
              inc.setSeverity(IncidentSeverity.HIGH);
              inc.setStatus(IncidentStatus.OPEN);
              inc.setDescription("JPA round-trip incident");
              inc.setDiagnosticPayload("{\"voltage\":51.2}");
              inc.setOccurredAt(fixedTime);
              inc = incidents.saveAndFlush(inc);

              OperationalAlert alert = new OperationalAlert();
              alert.setHub(hubC);
              alert.setResourceCategory(AlertResourceCategory.CHARGING);
              alert.setStatus(AlertStatus.OPEN);
              alert.setOccupancyPercent(new BigDecimal("88.50"));
              alert.setThresholdPercent(85);
              alert.setEvaluationMode(AlertEvaluationMode.CURRENT);
              alert.setConfigVersion(1L);
              alert = alerts.saveAndFlush(alert);

              AuditLog log = new AuditLog();
              log.setActorUser(operator);
              log.setActionType("JPA_TEST");
              log.setUseCaseCode("UC28");
              log.setTargetType("VEHICLE");
              log.setTargetId(String.valueOf(pev.getId()));
              log.setOldValueJson("{\"battery\":70}");
              log.setNewValueJson("{\"battery\":77}");
              log = auditLogs.saveAndFlush(log);

              ProcessedCommand cmd = new ProcessedCommand();
              cmd.setActorUser(operator);
              cmd.setActionType("JPA_CMD");
              cmd.setCommandId("cmd-jpa-" + System.nanoTime());
              cmd.setPayloadHash("abc123");
              cmd.setHttpStatus(200);
              cmd.setResponseJson("{\"ok\":true}");
              cmd = processedCommands.saveAndFlush(cmd);

              entities.flush();
              entities.clear();

              assertTrue(telemetryEvents.existsByEventId(evt.getEventId()));
              var loadedEvt = telemetryEvents.findById(evt.getId()).orElseThrow();
              assertEquals(TelemetrySource.IOT, loadedEvt.getSource());
              assertEquals(TelemetryProcessingStatus.APPLIED, loadedEvt.getProcessingStatus());
              assertEquals(fixedTime.toInstant(), loadedEvt.getOccurredAt().toInstant());
              assertTrue(loadedEvt.getPayload().contains("77"));

              var loadedSim = simulationRuns.findByRunCodeIgnoreCase("RUN-JPA-01").orElseThrow();
              assertEquals(SimulationRunStatus.COMPLETED, loadedSim.getStatus());
              assertEquals(1, simulationRecommendations.findByRunIdOrderByIdAsc(loadedSim.getId()).size());

              assertTrue(
                  alerts
                      .findByHubIdAndResourceCategoryAndStatus(
                          hubC.getId(), AlertResourceCategory.CHARGING, AlertStatus.OPEN)
                      .isPresent());
              assertTrue(
                  incidents.existsByVehicleIdAndStatusIn(
                      pev.getId(), List.of(IncidentStatus.OPEN, IncidentStatus.ESCALATED)));

              SystemConfig cfg = systemConfigs.findById(1).orElseThrow();
              assertEquals(ForecastingStrategyType.ThresholdBased, cfg.getForecastingStrategy());
              assertEquals(0, new BigDecimal("0.50").compareTo(cfg.getBatteryWeight()));
            });
  }
}
