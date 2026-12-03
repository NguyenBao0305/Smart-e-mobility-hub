package com.room209.semh.api.dto.telemetry;

import com.room209.semh.api.dto.common.ResourceVersionRef;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;

public record DemoConnectionRequest(
    @NotBlank String commandId,
    @Positive Long sessionId,
    @NotNull @Positive Long chargingPointId,
    @Pattern(regexp = "CONNECT|DISCONNECT") @NotBlank String action,
    @NotEmpty List<@Valid ResourceVersionRef> versions) {}
