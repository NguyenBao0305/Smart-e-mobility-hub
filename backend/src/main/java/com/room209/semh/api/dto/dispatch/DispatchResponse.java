package com.room209.semh.api.dto.dispatch;

import java.time.OffsetDateTime;
import java.util.List;

public record DispatchResponse(
    long orderId,
    String code,
    String status,
    long sourceHubId,
    long targetHubId,
    int vehicleCount,
    OffsetDateTime createdAt,
    List<Item> items) {
  public record Item(long vehicleId, Long sourceSpaceId, Long targetSpaceId) {}
}
