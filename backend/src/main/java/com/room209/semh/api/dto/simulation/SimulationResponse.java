package com.room209.semh.api.dto.simulation;

import java.util.*;

public record SimulationResponse(
    long runId,
    String scenarioCode,
    String status,
    long seed,
    long baseConfigVersion,
    String source,
    Map<String, Object> parameters,
    Map<String, Object> initialSnapshot,
    Map<String, Object> configSnapshot,
    Map<String, Object> result,
    String failureReason,
    List<Recommendation> recommendations) {
  public record Recommendation(
      long id,
      String code,
      String type,
      String title,
      String status,
      long version,
      Map<String, Object> actionPayload,
      Object appliedResult) {}
}
