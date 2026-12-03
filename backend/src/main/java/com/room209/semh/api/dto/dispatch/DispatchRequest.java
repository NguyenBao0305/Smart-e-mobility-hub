package com.room209.semh.api.dto.dispatch;

import com.room209.semh.api.dto.common.ResourceVersionRef;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;

public record DispatchRequest(
    @NotBlank @Size(max = 80) String commandId,
    @NotNull @Positive Long sourceHubId,
    @NotNull @Positive Long targetHubId,
    @NotEmpty @Size(max = 100) List<@NotNull @Positive Long> vehicleIds,
    @NotEmpty List<@NotNull @Positive Long> targetSpaceIds,
    @NotEmpty List<@Valid ResourceVersionRef> versions,
    @Size(max = 1000) String note) {}
