package com.room209.semh.api.dto.telemetry;

import jakarta.validation.constraints.*;

public record DemoVerifyRequest(
    @NotBlank @Size(max=80) String commandId,
    @NotBlank @Pattern(regexp="VEHICLE|CHARGING_POINT|PARKING_SPACE") String resourceType,
    @NotNull @Positive Long resourceId,
    @NotNull @PositiveOrZero Long expectedResourceVersion,
    @NotNull @PositiveOrZero Long expectedAllocationVersion,
    @Min(0) @Max(100) Integer batteryLevel) {}
