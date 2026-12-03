package com.room209.semh.api.dto.simulation;

import jakarta.validation.constraints.*;
import java.util.Map;

public record SimulationRequest(
    @NotBlank String scenarioCode,
    Map<String, Object> parameters,
    @Min(1) @Max(240) int duration,
    long randomSeed) {}
