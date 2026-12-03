package com.room209.semh.api.controller;

import com.room209.semh.api.dto.telemetry.*;
import com.room209.semh.security.CurrentUser;
import com.room209.semh.service.TelemetryService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/demo")
public class TelemetryController {
  private final TelemetryService service;
  private final CurrentUser current;

  public TelemetryController(TelemetryService service, CurrentUser current) {
    this.service = service;
    this.current = current;
  }

  public record Command(@NotBlank String commandId) {}

  @PostMapping("/connections")
  public Object connection(@Valid @RequestBody DemoConnectionRequest r) {
    return service.connection(current.operator(), r);
  }

  @PostMapping("/refresh")
  public Object refresh(@Valid @RequestBody Command r) {
    return service.refresh(current.operator(), r.commandId());
  }

  @PostMapping("/verify")
  public Object verify(@Valid @RequestBody DemoVerifyRequest r) {
    return service.verifyDemoResource(current.get(), r);
  }

  public record HeartbeatToggleRequest(boolean enabled) {}

  @GetMapping("/heartbeat")
  public Object getHeartbeat() {
    current.operator();
    return service.getHeartbeatStatus();
  }

  @PostMapping("/heartbeat")
  public Object toggleHeartbeat(@RequestBody HeartbeatToggleRequest r) {
    return service.setHeartbeatEnabled(current.operator(), r.enabled());
  }
}
