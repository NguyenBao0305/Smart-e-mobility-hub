package com.room209.semh.api.dto.common;

import jakarta.validation.constraints.*;

public record ResourceVersionRef(
    @NotBlank String resourceType,
    @NotNull @Positive Long resourceId,
    @NotNull @PositiveOrZero Long expectedResourceVersion,
    @NotNull @PositiveOrZero Long expectedAllocationVersion) {}
