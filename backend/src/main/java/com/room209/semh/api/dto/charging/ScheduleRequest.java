package com.room209.semh.api.dto.charging;

import com.room209.semh.api.dto.common.ResourceVersionRef;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.List;

public record ScheduleRequest(
    @NotBlank String commandId,
    @NotNull @Positive Long vehicleId,
    @NotNull @Positive Long hubId,
    @NotNull @Positive Long chargingPointId,
    @NotNull OffsetDateTime startTime,
    @NotNull OffsetDateTime endTime,
    @NotEmpty List<@Valid ResourceVersionRef> versions) {}
