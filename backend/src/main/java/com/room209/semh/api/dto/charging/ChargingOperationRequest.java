package com.room209.semh.api.dto.charging;

import com.room209.semh.api.dto.common.ResourceVersionRef;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.List;

public record ChargingOperationRequest(
    @NotBlank @Size(max = 80) String commandId,
    @NotNull @PositiveOrZero Long expectedVersion,
    @Size(max = 1000) String reason,
    @Positive Integer manualOverrideRank,
    Boolean emergencyOverride,
    OffsetDateTime overrideExpiresAt,
    List<@Valid ResourceVersionRef> versions) {
  public ChargingOperationRequest { if (emergencyOverride == null) emergencyOverride = false; }
}
