package com.room209.semh.api.controller;

import com.room209.semh.api.dto.charging.*;
import com.room209.semh.common.Json;
import com.room209.semh.security.CurrentUser;
import com.room209.semh.service.ChargingService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class ChargingController {
  private final ChargingService service;
  private final CurrentUser current;
  private final Json json;

  public ChargingController(ChargingService service, CurrentUser current, Json json) {
    this.service = service;
    this.current = current;
    this.json = json;
  }

  @GetMapping("/occ/charging/sessions")
  public Object list(
      @RequestParam(required = false) Long hubId,
      @RequestParam(required = false) String status,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "10") int size) {
    current.operator();
    return service.list(hubId, status, page, size);
  }

  @GetMapping("/occ/charging/sessions/{id}")
  public ChargingResponse get(@PathVariable long id) {
    current.operator();
    return json.convert(service.get(id), ChargingResponse.class);
  }

  @PostMapping("/charging/requests")
  @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
  public ChargingResponse request(@Valid @RequestBody ChargingRequest r) {
    return json.convert(service.request(current.get(), r), ChargingResponse.class);
  }

  @PostMapping("/occ/charging/sessions/{id}/{action:approve|reject|override|pause|resume|stop}")
  public ChargingResponse operate(
      @PathVariable long id,
      @PathVariable String action,
      @Valid @RequestBody ChargingOperationRequest r) {
    return json.convert(service.operate(current.operator(), id, action, r), ChargingResponse.class);
  }

  public record ChargingReorderRequest(Long hubId, List<Long> sessionIds) {}

  @PostMapping("/occ/charging/reorder")
  public Object reorder(@Valid @RequestBody ChargingReorderRequest r) {
    return service.reorderQueue(current.operator(), r.hubId(), r.sessionIds());
  }

  @PostMapping("/occ/charging/recalculate")
  public Object recalculate() {
    return service.recalculate(current.operator());
  }

  @PostMapping("/charging/schedules")
  @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
  public ChargingResponse schedule(@Valid @RequestBody ScheduleRequest r) {
    return json.convert(service.scheduleByOwner(current.get(), r), ChargingResponse.class);
  }

  @PostMapping("/charging/sessions/{id}/cancel")
  public ChargingResponse cancel(
      @PathVariable long id, @Valid @RequestBody ChargingOperationRequest r) {
    return json.convert(service.cancel(current.get(), id, r), ChargingResponse.class);
  }

  @PostMapping("/charging/sessions/{id}/check-in")
  public ChargingResponse checkIn(
      @PathVariable long id, @Valid @RequestBody ChargingOperationRequest r) {
    return json.convert(service.checkInByOwner(current.get(), id, r), ChargingResponse.class);
  }

  @PostMapping("/occ/charging/sessions/{id}/recover")
  public ChargingResponse recover(
      @PathVariable long id, @Valid @RequestBody ChargingOperationRequest r) {
    return json.convert(service.recover(current.operator(), id, r), ChargingResponse.class);
  }
}
