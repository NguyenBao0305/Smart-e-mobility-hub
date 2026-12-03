package com.room209.semh.domain.policy;

import static com.room209.semh.common.Db.*;

import com.room209.semh.common.enums.*;
import com.room209.semh.domain.entity.ChargingPoint;
import com.room209.semh.domain.entity.ParkingSpace;
import com.room209.semh.domain.entity.Vehicle;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
public class ResourceEligibilityPolicy {

  public static final int MIN_BATTERY_FOR_PICKUP_OR_RESERVE = 25;
  public static final int MIN_BATTERY_FOR_REDISTRIBUTION = 30;
  public static final int AUTO_CHARGE_RETURN_THRESHOLD = 80;
  public static final int EMERGENCY_CHARGE_PRIORITY_THRESHOLD = 20;

  public record EligibilityCheckResult(boolean eligible, String reasonCode, String message) {
    public static EligibilityCheckResult ok() {
      return new EligibilityCheckResult(true, "OK", "Đủ điều kiện phân bổ và khai thác.");
    }

    public static EligibilityCheckResult fail(String reasonCode, String message) {
      return new EligibilityCheckResult(false, reasonCode, message);
    }
  }

  /** Kiểm tra xe dùng chung (SHARED) có đủ điều kiện để Đặt giữ (UC06) hoặc Nhận xe (UC08). */
  public EligibilityCheckResult evaluateVehicleForReserveOrPickup(Vehicle vehicle) {
    if (vehicle == null) {
      return EligibilityCheckResult.fail("VEHICLE_NOT_FOUND", "Phương tiện không tồn tại.");
    }
    if (vehicle.getOwnershipType() != OwnershipType.SHARED) {
      return EligibilityCheckResult.fail(
          "NOT_SHARED_VEHICLE", "Xe cá nhân không được dùng để đặt/thuê chuyến đi chung.");
    }
    if (vehicle.getReadiness() != ResourceReadiness.VERIFIED) {
      return EligibilityCheckResult.fail(
          "VEHICLE_NOT_VERIFIED", "Phương tiện chưa xác minh thiết bị IoT hoặc đã ngừng khai thác.");
    }
    if (vehicle.getStatus() == VehicleStatus.OutOfService) {
      return EligibilityCheckResult.fail(
          "VEHICLE_OUT_OF_SERVICE", "Phương tiện đang tạm ngưng phục vụ / có sự cố.");
    }
    if (vehicle.isCableConnected()) {
      return EligibilityCheckResult.fail(
          "CABLE_STILL_CONNECTED", "Phương tiện đang gắn cáp sạc, không thể giao cho chuyến mới.");
    }
    if (vehicle.getBatteryLevel() == null) {
      return EligibilityCheckResult.fail(
          "BATTERY_DATA_UNKNOWN", "Chưa có dữ liệu mức pin hợp lệ từ cảm biến.");
    }
    if (vehicle.getBatteryLevel() < MIN_BATTERY_FOR_PICKUP_OR_RESERVE) {
      return EligibilityCheckResult.fail(
          "BATTERY_BELOW_25_PERCENT",
          "Mức pin hiện tại ("
              + vehicle.getBatteryLevel()
              + "%) dưới ngưỡng tối thiểu 25% để đặt/nhận xe.");
    }
    return EligibilityCheckResult.ok();
  }

  /**
   * Kiểm tra xe dùng chung có đủ điều kiện để Điều phối giữa các Hub (UC18: Available & pin >=
   * 30%).
   */
  public EligibilityCheckResult evaluateVehicleForRedistribution(Vehicle vehicle) {
    EligibilityCheckResult base = evaluateVehicleForReserveOrPickup(vehicle);
    if (!base.eligible()) {
      return base;
    }
    if (vehicle.getStatus() != VehicleStatus.Available) {
      return EligibilityCheckResult.fail(
          "VEHICLE_NOT_AVAILABLE", "Chỉ điều phối được xe đang ở trạng thái Available.");
    }
    if (vehicle.getBatteryLevel() < MIN_BATTERY_FOR_REDISTRIBUTION) {
      return EligibilityCheckResult.fail(
          "BATTERY_BELOW_30_PERCENT",
          "Mức pin hiện tại ("
              + vehicle.getBatteryLevel()
              + "%) dưới ngưỡng 30% để điều phối giữa các Hub.");
    }
    return EligibilityCheckResult.ok();
  }

  /** Kiểm tra ô đỗ (ParkingSpace) cho giữ chỗ tức thời (UC07) hoặc đặt trước tương lai (UC13). */
  public EligibilityCheckResult evaluateParkingSpace(ParkingSpace space, AllocationMode mode) {
    if (space == null) {
      return EligibilityCheckResult.fail("SPACE_NOT_FOUND", "Ô đỗ không tồn tại.");
    }
    if (space.getHub().getOperationalStatus() != HubOperationalStatus.ACTIVE) {
      return EligibilityCheckResult.fail("HUB_INACTIVE", "Hub chứa ô đỗ đã ngừng khai thác.");
    }
    if (space.getStatus() == ParkingSpaceStatus.OutOfService) {
      return EligibilityCheckResult.fail("SPACE_OUT_OF_SERVICE", "Ô đỗ đang bị khóa / bảo trì.");
    }
    if (mode == AllocationMode.IMMEDIATE && space.getStatus() != ParkingSpaceStatus.Available) {
      return EligibilityCheckResult.fail(
          "SPACE_NOT_AVAILABLE_NOW",
          "Ô đỗ hiện không trống (trạng thái: " + space.getStatus() + ").");
    }
    return EligibilityCheckResult.ok();
  }

  /**
   * Kiểm tra cổng sạc (ChargingPoint) cho cấp phát tức thời hoặc đặt lịch sạc tương lai (UC14,
   * UC20). Theo V3 & BACKEND_DESIGN: ChargingPoint có 4 trạng thái (Available, Reserved, Occupied,
   * OutOfService).
   */
  public EligibilityCheckResult evaluateChargingPoint(
      ChargingPoint point, ConnectorType requiredConnector, AllocationMode mode) {
    if (point == null) {
      return EligibilityCheckResult.fail("POINT_NOT_FOUND", "Cổng sạc không tồn tại.");
    }
    if (point.getHub().getOperationalStatus() != HubOperationalStatus.ACTIVE) {
      return EligibilityCheckResult.fail("HUB_INACTIVE", "Hub chứa cổng sạc đã ngừng khai thác.");
    }
    if (point.getReadiness() != ResourceReadiness.VERIFIED) {
      return EligibilityCheckResult.fail(
          "POINT_NOT_VERIFIED", "Cổng sạc chưa xác minh kết nối hoặc đã ngừng khai thác.");
    }
    if (point.getStatus() == ChargingPointStatus.OutOfService) {
      return EligibilityCheckResult.fail(
          "POINT_OUT_OF_SERVICE", "Cổng sạc đang gặp sự cố / tạm ngưng phục vụ.");
    }
    if (requiredConnector != null && point.getConnectorType() != requiredConnector) {
      return EligibilityCheckResult.fail(
          "CONNECTOR_MISMATCH",
          "Đầu cắm cổng sạc ("
              + point.getConnectorType()
              + ") không tương thích với loại xe ("
              + requiredConnector
              + ").");
    }
    if (mode == AllocationMode.IMMEDIATE) {
      if (point.getStatus() != ChargingPointStatus.Available || point.isCableConnected()) {
        return EligibilityCheckResult.fail(
            "POINT_OCCUPIED_OR_CABLE_ATTACHED",
            "Cổng sạc hiện đang bận hoặc vẫn còn cáp kết nối chưa rút.");
      }
    }
    return EligibilityCheckResult.ok();
  }

  public boolean requiresAutoChargingAfterReturn(Integer batteryLevel) {
    return batteryLevel != null && batteryLevel < AUTO_CHARGE_RETURN_THRESHOLD;
  }

  public boolean isEmergencyChargingBattery(Integer batteryLevel) {
    return batteryLevel != null && batteryLevel < EMERGENCY_CHARGE_PRIORITY_THRESHOLD;
  }

  public static void sharedVehicle(
      Map<String, Object> v, int minimumBattery, OffsetDateTime now, Duration freshness) {
    check(
        "SHARED".equals(v.get("ownership_type")) && "Available".equals(v.get("status")),
        "VEHICLE_UNAVAILABLE",
        "Xe không khả dụng");
    ready(v, now, freshness);
    check(
        v.get("battery_level") instanceof Number n && n.intValue() >= minimumBattery,
        "BATTERY_TOO_LOW",
        "Pin chưa đủ điều kiện");
    check(
        !Boolean.TRUE.equals(v.get("cable_connected")) && v.get("active_hold_id") == null,
        "VEHICLE_HELD",
        "Xe đang cắm cáp hoặc được giữ");
  }

  public static void ready(Map<String, Object> r, OffsetDateTime now, Duration freshness) {
    check(
        "VERIFIED".equals(r.get("readiness")) && !"OutOfService".equals(r.get("status")),
        "NOT_READY",
        "Tài nguyên chưa sẵn sàng");
    var t = time(r.get("last_telemetry_at"));
    check(
        t != null && !t.plus(freshness).isBefore(now) && !t.isAfter(now.plusSeconds(5)),
        "STALE_DATA",
        "Thiếu dữ liệu mới");
  }
}
