package com.room209.semh.api.dto.simulation;

import com.room209.semh.api.dto.common.ResourceVersionRef;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;

public record ApplyRecommendationRequest(
    @NotBlank String commandId,
    @NotNull @PositiveOrZero Long expectedRecommendationVersion,
    @NotNull @Positive Long expectedConfigVersion,
    @NotEmpty List<@Valid ResourceVersionRef> versions) {}
