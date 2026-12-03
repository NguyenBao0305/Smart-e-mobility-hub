package com.room209.semh;

import static org.junit.jupiter.api.Assertions.*;

import com.room209.semh.api.controller.*;
import com.room209.semh.api.error.GlobalExceptionHandler;
import com.room209.semh.domain.policy.MetricsPolicy;
import com.room209.semh.domain.policy.ResourceEligibilityPolicy;
import com.room209.semh.domain.repository.*;
import com.room209.semh.integration.PostgresIntegrationTestSupport;
import com.room209.semh.service.*;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.web.bind.annotation.RestController;

class SmartEMobilityHubApplicationTest extends PostgresIntegrationTestSupport {

  @Autowired private ApplicationContext context;

  @Test
  void contextBootsAndRegistersAll17RestControllers() {
    Map<String, Object> controllers = context.getBeansWithAnnotation(RestController.class);
    Set<Class<?>> expectedControllers =
        Set.of(
            AdminHubController.class,
            AdminResourceController.class,
            AdminUserController.class,
            AssistedTripController.class,
            AuthController.class,
            CatalogController.class,
            ChargingController.class,
            DispatchController.class,
            IncidentController.class,
            IoTMonitorController.class,
            MonitoringController.class,
            ReservationController.class,
            SimulationController.class,
            StudentChargingController.class,
            TelemetryController.class,
            TripController.class,
            UserProfileController.class);

    Set<Class<?>> registeredClasses =
        controllers.values().stream()
            .map(org.springframework.aop.support.AopUtils::getTargetClass)
            .filter(c -> c.getPackageName().startsWith("com.room209.semh.api.controller"))
            .collect(Collectors.toSet());
    assertEquals(17, registeredClasses.size(), "Expected exactly 17 @RestController beans per ch4");
    assertEquals(expectedControllers, registeredClasses);
    assertNotNull(context.getBean(GlobalExceptionHandler.class));
    assertNotNull(context.getBean(SmartEMobilityHubApplication.class));
  }

  @Test
  void coreServicesPoliciesAndRepositoriesAreRegistered() {
    List<Class<?>> requiredBeans =
        List.of(
            LocalReservationService.class,
            ResourceAllocationService.class,
            TripService.class,
            ChargingService.class,
            MonitoringService.class,
            AlertService.class,
            DispatchService.class,
            IncidentService.class,
            SimulationService.class,
            TelemetryService.class,
            ResourceManagementService.class,
            UserManagementService.class,
            AuditService.class,
            IdempotentCommandService.class,
            CommandService.class,
            ReservationService.class,
            AutoChargingListener.class,
            ResourceEligibilityPolicy.class,
            MetricsPolicy.class,
            Clock.class,
            AuditLogRepository.class,
            ChargingPointRepository.class,
            ChargingSessionRepository.class,
            DispatchOrderRepository.class,
            HubRepository.class,
            IncidentRepository.class,
            OperationalAlertRepository.class,
            ParkingSpaceRepository.class,
            ProcessedCommandRepository.class,
            ReservationRepository.class,
            ResourceAllocationRepository.class,
            SimulationRecommendationRepository.class,
            SimulationRunRepository.class,
            SystemConfigRepository.class,
            TelemetryEventRepository.class,
            TripRepository.class,
            UserRepository.class,
            UserSessionRepository.class,
            VehicleRepository.class,
            VehicleTypeRepository.class);

    for (Class<?> beanType : requiredBeans) {
      assertNotNull(
          context.getBean(beanType), "Missing Spring bean for " + beanType.getSimpleName());
    }
    assertInstanceOf(MutableClock.class, context.getBean(Clock.class));
  }

  @Test
  void actuatorHealthEndpointReturnsHttp200UpWithoutAuth() throws Exception {
    var response = http(client(), "GET", "/actuator/health");
    assertEquals(200, response.statusCode(), response.body());
    var body = json.object(response.body());
    assertEquals("UP", body.get("status"));
  }
}
