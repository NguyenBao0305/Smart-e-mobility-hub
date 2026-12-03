package com.room209.semh.api.controller;

import com.room209.semh.security.CurrentUser;
import com.room209.semh.service.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/occ")
public class MonitoringController {
  private final MonitoringService monitoring;
  private final AlertService alerts;
  private final CurrentUser current;

  public MonitoringController(
      MonitoringService monitoring, AlertService alerts, CurrentUser current) {
    this.monitoring = monitoring;
    this.alerts = alerts;
    this.current = current;
  }

  @GetMapping("/monitoring/overview")
  public com.room209.semh.api.dto.monitoring.MonitoringResponse overview(
      @RequestParam(required = false) Long hubId) {
    current.operator();
    return monitoring.overview(hubId);
  }

  @GetMapping("/monitoring/hubs/{hubId}/resources")
  public com.room209.semh.api.dto.monitoring.MonitoringResponse.HubResources resources(
      @PathVariable long hubId) {
    current.operator();
    return monitoring.resources(hubId);
  }

  @GetMapping("/alerts")
  public Object alerts(
      @RequestParam(required = false) Long hubId,
      @RequestParam(required = false) String category,
      @RequestParam(required = false) String status,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "10") int size) {
    current.operator();
    return alerts.list(hubId, category, status, page, size);
  }
}
