/**
 * Shared Vietnamese display labels and countdown formatting helpers for UI badges.
 * Internal API values should remain preserved in `data-status` attributes where applicable.
 */

const HUB_STATUS_LABELS: Record<string, string> = {
  ACTIVE: 'Hoạt động',
  DECOMMISSIONED: 'Ngừng khai thác'
};

const READINESS_LABELS: Record<string, string> = {
  VERIFIED: 'Đã xác thực',
  NOT_VERIFIED: 'Chưa xác thực',
  DECOMMISSIONED: 'Đã ngừng'
};

const VEHICLE_STATUS_LABELS: Record<string, string> = {
  Available: 'Sẵn sàng',
  Reserved: 'Đã đặt chỗ',
  InUse: 'Đang đi',
  WaitingForCharge: 'Chờ sạc',
  Charging: 'Đang sạc',
  OutOfService: 'Ngừng phục vụ'
};

const PARKING_STATUS_LABELS: Record<string, string> = {
  Available: 'Trống',
  Reserved: 'Đã giữ chỗ',
  Occupied: 'Đang sử dụng',
  OutOfService: 'Ngừng phục vụ'
};

const CHARGING_POINT_STATUS_LABELS: Record<string, string> = {
  Available: 'Sẵn sàng',
  Reserved: 'Đã giữ cổng',
  Occupied: 'Đang sạc',
  Active: 'Đang sạc',
  Paused: 'Tạm dừng',
  OutOfService: 'Ngừng phục vụ'
};

const CHARGING_SESSION_STATUS_LABELS: Record<string, string> = {
  PendingApproval: 'Chờ duyệt',
  Queued: 'Trong hàng đợi',
  Scheduled: 'Đã xếp lịch',
  Active: 'Đang sạc',
  Paused: 'Tạm dừng',
  Completed: 'Hoàn tất',
  Cancelled: 'Đã hủy',
  Expired: 'Quá hạn',
  InterruptedByFault: 'Gián đoạn sự cố'
};

const DISPATCH_STATUS_LABELS: Record<string, string> = {
  COMPLETED: 'Hoàn tất',
  CANCELLED: 'Đã hủy'
};

const INCIDENT_STATUS_LABELS: Record<string, string> = {
  OPEN: 'Đang mở',
  ESCALATED: 'Đã chuyển cấp',
  RESOLVED: 'Đã khắc phục'
};

const INCIDENT_SEVERITY_LABELS: Record<string, string> = {
  LOW: 'Thấp',
  MEDIUM: 'Trung bình',
  HIGH: 'Cao',
  CRITICAL: 'Khẩn cấp'
};

const ALERT_CATEGORY_LABELS: Record<string, string> = {
  PARKING: 'Ô đỗ',
  CHARGING: 'Cổng sạc'
};

const ALERT_STATUS_LABELS: Record<string, string> = {
  OPEN: 'Đang mở',
  RESOLVED: 'Đã xử lý'
};

const SIMULATION_STATUS_LABELS: Record<string, string> = {
  RUNNING: 'Đang chạy',
  COMPLETED: 'Hoàn tất',
  FAILED: 'Thất bại'
};

const METRIC_QUALITY_LABELS: Record<string, string> = {
  FRESH: 'Trực tuyến',
  STALE_DATA: 'Dữ liệu quá hạn',
  NO_DATA: 'Chưa có dữ liệu',
  NO_USABLE_CAPACITY: 'Không có công suất khả dụng'
};

function lookup(map: Record<string, string>, value?: string | null): string {
  if (!value) return '—';
  return map[value] ?? value;
}

export function formatHubStatus(status?: string | null): string {
  return lookup(HUB_STATUS_LABELS, status);
}

export function formatReadinessLabel(readiness?: string | null): string {
  return lookup(READINESS_LABELS, readiness);
}

export function formatVehicleStatus(status?: string | null): string {
  return lookup(VEHICLE_STATUS_LABELS, status);
}

export function formatParkingStatus(status?: string | null): string {
  return lookup(PARKING_STATUS_LABELS, status);
}

export function formatChargingPointStatus(status?: string | null): string {
  return lookup(CHARGING_POINT_STATUS_LABELS, status);
}

export function formatChargingSessionStatus(status?: string | null): string {
  return lookup(CHARGING_SESSION_STATUS_LABELS, status);
}

export function formatDispatchStatus(status?: string | null): string {
  return lookup(DISPATCH_STATUS_LABELS, status);
}

export function formatIncidentStatus(status?: string | null): string {
  return lookup(INCIDENT_STATUS_LABELS, status);
}

export function formatIncidentSeverity(severity?: string | null): string {
  return lookup(INCIDENT_SEVERITY_LABELS, severity);
}

export function formatAlertCategory(category?: string | null): string {
  return lookup(ALERT_CATEGORY_LABELS, category);
}

export function formatAlertStatus(status?: string | null): string {
  return lookup(ALERT_STATUS_LABELS, status);
}

export function formatSimulationStatus(status?: string | null): string {
  return lookup(SIMULATION_STATUS_LABELS, status);
}

export function formatMetricQuality(quality?: string | null): string {
  return lookup(METRIC_QUALITY_LABELS, quality);
}

export function formatResourceStatus(status?: string | null): string {
  if (!status) return '—';
  return VEHICLE_STATUS_LABELS[status] ?? CHARGING_POINT_STATUS_LABELS[status] ?? PARKING_STATUS_LABELS[status] ?? status;
}

export function formatMmSs(totalSeconds: number): string {
  const clamped = Math.max(0, Math.floor(totalSeconds));
  const mins = Math.floor(clamped / 60);
  const secs = clamped % 60;
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}
