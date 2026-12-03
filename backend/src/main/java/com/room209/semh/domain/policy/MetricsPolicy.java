package com.room209.semh.domain.policy;

import com.room209.semh.common.enums.*;
import com.room209.semh.domain.entity.*;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * Pure occupancy calculation shared by monitoring, alerts and What-if. Caller supplies counts from
 * the same snapshot/context and assesses freshness. This class does not decide which resource
 * statuses are usable or occupied.
 */
public final class MetricsPolicy {
  private final java.time.Clock clock;
  private final java.time.Duration freshness;

  public MetricsPolicy() {
    this(java.time.Clock.systemUTC(), java.time.Duration.ofMinutes(10));
  }

  public MetricsPolicy(java.time.Clock clock, java.time.Duration freshness) {
    this.clock = clock;
    this.freshness = freshness;
  }

  private String quality(java.time.OffsetDateTime observed) {
    var now = java.time.OffsetDateTime.now(clock);
    if (observed == null) return "MISSING_DATA";
    if (observed.isAfter(now.plusSeconds(5))) return "INCONSISTENT_DATA";
    return observed.plus(freshness).isBefore(now) ? "STALE_DATA" : null;
  }

  public enum DataQuality {
    VALID,
    MISSING_DATA,
    STALE_DATA,
    INCONSISTENT_DATA
  }

  public enum UnavailableReason {
    MISSING_DATA,
    STALE_DATA,
    INCONSISTENT_DATA,
    NO_USABLE_CAPACITY
  }

  /** null counts mean unknown, not zero. usableCount excludes unusable resources. */
  public record OccupancyInput(Long occupiedCount, Long usableCount, DataQuality quality) {}

  /** percent is on the 0..100 scale; null means N/A, with an explicit reason. */
  public record OccupancyResult(BigDecimal percent, UnavailableReason reason) {}

  public OccupancyResult calculateOccupancy(OccupancyInput input) {
    Objects.requireNonNull(input, "input is required");
    Objects.requireNonNull(input.quality(), "quality is required");

    if (input.quality() != DataQuality.VALID) {
      return unavailable(
          switch (input.quality()) {
            case MISSING_DATA -> UnavailableReason.MISSING_DATA;
            case STALE_DATA -> UnavailableReason.STALE_DATA;
            case INCONSISTENT_DATA -> UnavailableReason.INCONSISTENT_DATA;
            case VALID -> throw new IllegalStateException("Handled below");
          });
    }

    Long occupied = input.occupiedCount();
    Long usable = input.usableCount();
    if (occupied == null || usable == null) {
      return unavailable(UnavailableReason.MISSING_DATA);
    }
    if (occupied < 0 || usable < 0 || occupied > usable) {
      return unavailable(UnavailableReason.INCONSISTENT_DATA);
    }
    if (usable == 0) {
      return unavailable(UnavailableReason.NO_USABLE_CAPACITY);
    }

    // DECIMAL128 retains precision for downstream use; UI formatting is separate.
    BigDecimal percent =
        BigDecimal.valueOf(occupied)
            .multiply(BigDecimal.valueOf(100))
            .divide(BigDecimal.valueOf(usable), java.math.MathContext.DECIMAL128);
    return new OccupancyResult(percent, null);
  }

  private OccupancyResult unavailable(UnavailableReason reason) {
    return new OccupancyResult(null, reason);
  }

  public record CategoryMetrics(
      AlertResourceCategory category,
      boolean valid,
      String invalidReason,
      int usableCount,
      int occupiedCount,
      int reservedCount,
      int availableCount,
      BigDecimal occupancyPercent,
      boolean thresholdExceeded) {
    public static CategoryMetrics invalid(AlertResourceCategory category, String reason) {
      return new CategoryMetrics(category, false, reason, 0, 0, 0, 0, null, false);
    }
  }

  public record HubPowerMetrics(
      BigDecimal currentUsedPowerKw,
      BigDecimal maxPowerLimitKw,
      BigDecimal powerLoadPercent,
      boolean overloaded) {}

  /**
   * Tính chỉ số chiếm dụng Đỗ xe (PARKING) trên tập bản ghi parking_spaces thực tế của Hub. Parking
   * occupancy chỉ tính Occupied; Reserved hiển thị tách riêng.
   */
  public CategoryMetrics evaluateParkingMetrics(
      Hub hub, List<ParkingSpace> spaces, int thresholdPercent) {
    if (hub == null || hub.getOperationalStatus() != HubOperationalStatus.ACTIVE) {
      return CategoryMetrics.invalid(AlertResourceCategory.PARKING, "HUB_NOT_ACTIVE");
    }
    if (spaces == null || spaces.isEmpty()) {
      return CategoryMetrics.invalid(AlertResourceCategory.PARKING, "NO_PARKING_SPACES_CONFIGURED");
    }

    int usable = 0;
    int occupied = 0;
    int reserved = 0;
    int available = 0;

    for (ParkingSpace space : spaces) {
      if (space.getStatus() == ParkingSpaceStatus.OutOfService
          || space.getReadiness() != ResourceReadiness.VERIFIED) {
        continue;
      }
      String invalid = quality(space.getLastUpdatedAt());
      if (invalid != null) return CategoryMetrics.invalid(AlertResourceCategory.PARKING, invalid);
      usable++;
      switch (space.getStatus()) {
        case Occupied -> occupied++;
        case Reserved -> reserved++;
        case Available -> available++;
        default -> {}
      }
    }

    if (usable == 0) {
      return CategoryMetrics.invalid(AlertResourceCategory.PARKING, "ZERO_USABLE_PARKING_SPACES");
    }

    BigDecimal percent =
        calculateOccupancy(new OccupancyInput((long) occupied, (long) usable, DataQuality.VALID))
            .percent();
    boolean exceeded = percent.compareTo(BigDecimal.valueOf(thresholdPercent)) >= 0;

    return new CategoryMetrics(
        AlertResourceCategory.PARKING,
        true,
        "OK",
        usable,
        occupied,
        reserved,
        available,
        percent,
        exceeded);
  }

  /**
   * Tính chỉ số chiếm dụng Cổng sạc (CHARGING) trên tập charging_points thực tế đã xác minh
   * (VERIFIED). Charging occupancy gồm cả Reserved và Occupied theo chuẩn 4 trạng thái V3.
   */
  public CategoryMetrics evaluateChargingMetrics(
      Hub hub, List<ChargingPoint> points, int thresholdPercent) {
    if (hub == null || hub.getOperationalStatus() != HubOperationalStatus.ACTIVE) {
      return CategoryMetrics.invalid(AlertResourceCategory.CHARGING, "HUB_NOT_ACTIVE");
    }
    if (points == null || points.isEmpty()) {
      return CategoryMetrics.invalid(
          AlertResourceCategory.CHARGING, "NO_CHARGING_POINTS_CONFIGURED");
    }

    int usable = 0;
    int occupied = 0;
    int reserved = 0;
    int available = 0;

    for (ChargingPoint point : points) {
      if (point.getReadiness() != ResourceReadiness.VERIFIED
          || point.getStatus() == ChargingPointStatus.OutOfService) {
        continue;
      }
      String invalid = quality(point.getLastTelemetryAt());
      if (invalid != null) return CategoryMetrics.invalid(AlertResourceCategory.CHARGING, invalid);
      usable++;
      switch (point.getStatus()) {
        case Occupied -> occupied++;
        case Reserved -> reserved++;
        case Available -> available++;
        default -> {}
      }
    }

    if (usable == 0) {
      return CategoryMetrics.invalid(AlertResourceCategory.CHARGING, "ZERO_USABLE_CHARGING_POINTS");
    }

    int activeAndReserved = occupied + reserved;
    BigDecimal percent =
        calculateOccupancy(
                new OccupancyInput((long) activeAndReserved, (long) usable, DataQuality.VALID))
            .percent();
    boolean exceeded = percent.compareTo(BigDecimal.valueOf(thresholdPercent)) >= 0;

    return new CategoryMetrics(
        AlertResourceCategory.CHARGING,
        true,
        "OK",
        usable,
        occupied,
        reserved,
        available,
        percent,
        exceeded);
  }

  /** Tính tổng phụ tải công suất điện (kW) tách biệt với tỷ lệ chiếm dụng cổng sạc. */
  public HubPowerMetrics evaluatePowerMetrics(Hub hub, List<ChargingPoint> points) {
    BigDecimal usedKw = BigDecimal.ZERO;
    if (points != null) {
      for (ChargingPoint cp : points) {
        if (cp.getCurrentPowerKw() != null
            && cp.getCurrentPowerKw().compareTo(BigDecimal.ZERO) > 0) {
          usedKw = usedKw.add(cp.getCurrentPowerKw());
        }
      }
    }
    BigDecimal maxKw =
        (hub != null
                && hub.getMaxPowerLimitKw() != null
                && hub.getMaxPowerLimitKw().compareTo(BigDecimal.ZERO) > 0)
            ? hub.getMaxPowerLimitKw()
            : new BigDecimal("60.00");

    BigDecimal loadPercent =
        usedKw.multiply(new BigDecimal("100")).divide(maxKw, 2, java.math.RoundingMode.HALF_UP);
    boolean overloaded = usedKw.compareTo(maxKw) > 0;

    return new HubPowerMetrics(usedKw, maxKw, loadPercent, overloaded);
  }
}
