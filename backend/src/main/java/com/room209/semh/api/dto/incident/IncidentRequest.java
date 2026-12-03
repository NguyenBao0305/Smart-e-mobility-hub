package com.room209.semh.api.dto.incident;

import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;

public record IncidentRequest(
    @NotBlank String commandId,
    @NotBlank @Pattern(regexp = "VEHICLE|CHARGING_POINT") String deviceType,
    @NotNull @Positive Long resourceId,
    @NotBlank @Size(max = 50) String errorCode,
    @NotBlank @Pattern(regexp = "LOW|MEDIUM|HIGH|CRITICAL") String severity,
    @NotBlank @Size(max = 4000) String description) {
  public record Action(
      @NotBlank String commandId,
      @NotNull @PositiveOrZero Long expectedVersion,
      @NotBlank @Size(max = 1000) String reason,
      @Size(max = 100) String team,
      OffsetDateTime eta) {}
}
