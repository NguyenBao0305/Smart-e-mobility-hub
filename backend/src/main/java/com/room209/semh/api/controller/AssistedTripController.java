package com.room209.semh.api.controller;

import com.room209.semh.security.CurrentUser;
import com.room209.semh.service.TripService;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/occ/trips")
public class AssistedTripController {
  private final TripService service;
  private final CurrentUser current;

  public AssistedTripController(TripService service, CurrentUser current) {
    this.service = service;
    this.current = current;
  }

  @GetMapping("/assistance")
  public TripService.Page assistance(
      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "10") int size) {
    current.operator();
    return service.assistance(page, size);
  }

  @PostMapping("/return")
  public TripService.View giveBack(
      Authentication a, @Valid @RequestBody TripService.AssistedReturn p) {
    var op = current.operator();
    String email = op.email() != null ? op.email() : a.getName();
    return service.assist(email, p);
  }
}
