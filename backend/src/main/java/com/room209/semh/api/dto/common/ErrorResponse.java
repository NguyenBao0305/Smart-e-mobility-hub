package com.room209.semh.api.dto.common;

import java.time.OffsetDateTime;
import java.util.Map;

public record ErrorResponse(
    String code,
    String message,
    Map<String, String> fieldErrors,
    String path,
    OffsetDateTime timestamp,
    String traceId) {}
