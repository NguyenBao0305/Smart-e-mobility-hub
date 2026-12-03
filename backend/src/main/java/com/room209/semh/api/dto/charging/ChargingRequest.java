package com.room209.semh.api.dto.charging;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;

public record ChargingRequest(
    @NotBlank String commandId,
    @NotNull @Positive Long vehicleId,
    @NotNull @Positive Long hubId,
    @NotNull @DecimalMin("0") @DecimalMax("1") BigDecimal urgencyFactor) {}
