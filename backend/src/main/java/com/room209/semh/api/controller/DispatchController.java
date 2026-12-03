package com.room209.semh.api.controller;

import com.room209.semh.api.dto.dispatch.*;
import com.room209.semh.common.Json;
import com.room209.semh.security.CurrentUser;
import com.room209.semh.service.DispatchService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/occ/dispatch-orders")
public class DispatchController {
  private final DispatchService service;
  private final CurrentUser current;
  private final Json json;

  public DispatchController(DispatchService service, CurrentUser current, Json json) {
    this.service = service;
    this.current = current;
    this.json = json;
  }

  @GetMapping
  public Object list(
      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "10") int size) {
    current.operator();
    return service.list(page, size);
  }

  @GetMapping("/{id}")
  public DispatchResponse get(@PathVariable long id) {
    current.operator();
    return json.convert(service.get(id), DispatchResponse.class);
  }

  @PostMapping
  @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
  public DispatchResponse create(@Valid @RequestBody DispatchRequest request) {
    return json.convert(service.create(current.operator(), request), DispatchResponse.class);
  }
}
