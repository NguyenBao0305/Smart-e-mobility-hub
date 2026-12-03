package com.room209.semh.api.controller;

import com.room209.semh.api.dto.simulation.*;
import com.room209.semh.common.Json;
import com.room209.semh.security.CurrentUser;
import com.room209.semh.service.SimulationService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/occ/simulations")
public class SimulationController {
  private final SimulationService service;
  private final CurrentUser current;
  private final Json json;

  public SimulationController(SimulationService service, CurrentUser current, Json json) {
    this.service = service;
    this.current = current;
    this.json = json;
  }

  @PostMapping("/runs")
  @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
  public SimulationResponse run(@Valid @RequestBody SimulationRequest r) {
    return json.convert(service.run(current.operator(), r), SimulationResponse.class);
  }

  @GetMapping("/runs/{runId}/results")
  public SimulationResponse results(@PathVariable long runId) {
    return json.convert(service.results(current.operator(), runId), SimulationResponse.class);
  }

  @PostMapping("/recommendations/{id}/apply")
  public Object apply(@PathVariable long id, @Valid @RequestBody ApplyRecommendationRequest r) {
    return service.apply(current.operator(), id, r);
  }

  @PostMapping("/runs/{runId}/replay")
  @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
  public SimulationResponse replay(@PathVariable long runId) {
    return json.convert(service.replay(current.operator(), runId), SimulationResponse.class);
  }
}
