package com.room209.semh.api.controller;

import com.room209.semh.api.dto.incident.*;
import com.room209.semh.common.Json;
import com.room209.semh.security.CurrentUser;
import com.room209.semh.service.IncidentService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/occ/incidents")
public class IncidentController {
  private final IncidentService service;
  private final CurrentUser current;
  private final Json json;

  public IncidentController(IncidentService service, CurrentUser current, Json json) {
    this.service = service;
    this.current = current;
    this.json = json;
  }

  @GetMapping
  public Object list(
      @RequestParam(required = false) Long hubId,
      @RequestParam(required = false) String severity,
      @RequestParam(required = false) String status,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "10") int size) {
    current.operator();
    return service.list(hubId, severity, status, page, size);
  }

  @GetMapping("/{id}")
  public IncidentResponse get(@PathVariable long id) {
    current.operator();
    return json.convert(service.get(id), IncidentResponse.class);
  }

  @PostMapping
  @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
  public IncidentResponse create(@Valid @RequestBody IncidentRequest r) {
    return json.convert(service.report(current.operator(), r), IncidentResponse.class);
  }

  @PostMapping("/{id}/{action:acknowledge|diagnose|resolve|escalate}")
  public IncidentResponse act(
      @PathVariable long id,
      @PathVariable String action,
      @Valid @RequestBody IncidentRequest.Action r) {
    return json.convert(service.act(current.operator(), id, action, r), IncidentResponse.class);
  }
}
