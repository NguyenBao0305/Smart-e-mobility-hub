package com.room209.semh.api.dto.common;

import java.util.List;

public record PageResponse<T>(
    List<T> items, int page, int size, long totalElements, long totalPages) {
  public static <T> PageResponse<T> of(List<T> all, int page, int size) {
    if (page < 0 || size < 1 || size > 100)
      throw new com.room209.semh.common.exception.BusinessException(
          400, "INVALID_PAGE", "page>=0, size trong 1–100");
    int from = (int) Math.min((long) page * size, all.size());
    return new PageResponse<>(
        all.subList(from, Math.min(from + size, all.size())),
        page,
        size,
        all.size(),
        (all.size() + size - 1L) / size);
  }
}
