import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  IconAlertTriangle,
  IconArrowRight,
  IconCar,
  IconCharging,
  IconClock,
  IconPlug,
  IconRadio,
  IconRefresh,
} from '../components/common/Icons';
import './IoTMonitorPage.css';

type DeviceTypeFilter = '' | 'VEHICLE' | 'CHARGING_POINT' | 'HUB' | 'PARKING_SPACE';

type EventTypeFilter =
  | ''
  | 'CABLE_CONNECTED'
  | 'BATTERY_UPDATE'
  | 'CABLE_DISCONNECTED'
  | 'STATE_HEARTBEAT'
  | 'BATTERY_CRITICAL'
  | 'CHARGING_POINT_FAULT'
  | 'VEHICLE_BREAKDOWN'
  | 'SURGE_ARRIVAL'
  | 'MEASUREMENT';

interface IoTFeedSummary {
  totalEvents: number;
  activeCharging: number;
  scheduledCharging: number;
  queuedCharging: number;
  connectedPorts: number;
}

interface IoTLiveChargingItem {
  sessionId: number;
  code: string;
  status: string;
  requestSource: string;
  terminationReason: string | null;
  vehicleId: number;
  vehicleCode: string;
  vehicleStatus: string;
  batteryLevel: number | null;
  hubCode: string;
  hubName: string;
  pointCode: string | null;
  cableConnected: boolean;
  scheduledStartTime: string | null;
  scheduledEndTime: string | null;
  endedAt: string | null;
}

interface IoTEventItem {
  id: number;
  eventId: string;
  deviceType: string;
  deviceCode: string;
  eventType: string;
  source: string;
  occurredAt: string;
  processedAt: string;
  processingStatus: string;
  payload: Record<string, unknown>;
}

interface IoTFeedResponse {
  serverTime: string;
  mode: string;
  simulatorActive: boolean;
  hubScanIntervalSec: number;
  iotTickIntervalSec: number;
  summary: IoTFeedSummary;
  liveCharging: IoTLiveChargingItem[];
  events: IoTEventItem[];
}

interface SemanticPayloadBadge {
  key: string;
  text: string;
}

const POLL_INTERVAL_MS = 1000;
const DEFAULT_LIMIT = 80;

const EVENT_TYPE_PILLS: ReadonlyArray<{
  value: EventTypeFilter;
  label: string;
}> = [
  { value: '', label: 'Tất cả' },
  { value: 'CABLE_CONNECTED', label: 'CABLE_CONNECTED' },
  { value: 'BATTERY_UPDATE', label: 'BATTERY_UPDATE' },
  { value: 'CABLE_DISCONNECTED', label: 'CABLE_DISCONNECTED' },
  { value: 'STATE_HEARTBEAT', label: 'STATE_HEARTBEAT' },
  { value: 'BATTERY_CRITICAL', label: 'BATTERY_CRITICAL' },
  { value: 'CHARGING_POINT_FAULT', label: 'CHARGING_POINT_FAULT' },
  { value: 'VEHICLE_BREAKDOWN', label: 'VEHICLE_BREAKDOWN' },
];

const DEVICE_TYPE_OPTIONS: ReadonlyArray<{ value: DeviceTypeFilter; label: string }> = [
  { value: '', label: 'Tất cả thiết bị' },
  { value: 'VEHICLE', label: 'VEHICLE' },
  { value: 'CHARGING_POINT', label: 'CHARGING_POINT' },
  { value: 'HUB', label: 'HUB' },
  { value: 'PARKING_SPACE', label: 'PARKING_SPACE' },
];

const REQUEST_SOURCE_LABELS: Record<string, string> = {
  AUTO_HUB_SCAN: 'Quét Hub tự động',
  PRIVATE_ADVANCE: 'Đặt trước xe riêng',
  AUTO_POST_RETURN: 'Trả xe pin yếu',
  MANUAL_STUDENT: 'Yêu cầu thủ công',
  FAULT_RECOVERY: 'Khôi phục sau sự cố',
};

const SESSION_STATUS_META: Record<string, { label: string; variant: string }> = {
  Active: { label: 'Đang sạc', variant: 'active' },
  Scheduled: { label: 'Đã lên lịch', variant: 'scheduled' },
  Queued: { label: 'Hàng chờ', variant: 'queued' },
  Paused: { label: 'Tạm dừng', variant: 'neutral' },
  Completed: { label: 'Hoàn tất', variant: 'completed' },
  Expired: { label: 'Hết hạn', variant: 'neutral' },
  InterruptedByFault: { label: 'Sự cố', variant: 'fault' },
};

const TERMINATION_LABELS: Record<string, string> = {
  BATTERY_TARGET_REACHED: 'Đầy 100% pin',
  TIME_WINDOW_ENDED: 'Hết khung giờ',
  CABLE_DISCONNECTED: 'Đã rút cáp sạc',
  AUTO_DISCONNECT: 'Tự động rút cáp',
  CHARGING_POINT_FAULT: 'Sự cố trụ sạc',
  VEHICLE_BREAKDOWN: 'Xe gặp sự cố',
  MANUAL_STOP: 'Dừng thủ công',
};

const REASON_LABELS: Record<string, string> = {
  BATTERY_TARGET_REACHED: 'Đầy 100% pin',
  AUTO_DISCONNECT: 'Tự động rút cáp',
  CABLE_DISCONNECTED: 'Tự động rút cáp',
  TIME_WINDOW_ENDED: 'Hết khung giờ',
  CHARGING_POINT_FAULT: 'Sự cố trụ sạc',
  VEHICLE_BREAKDOWN: 'Xe gặp sự cố',
  MANUAL_STOP: 'Dừng thủ công',
};

function IconPause({ size = 14 }: { size?: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2.2"
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      <rect x="6" y="4" width="4" height="16" rx="1" />
      <rect x="14" y="4" width="4" height="16" rx="1" />
    </svg>
  );
}

function IconPlay({ size = 14 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" fill="currentColor" stroke="none">
      <polygon points="6 4 20 12 6 20 6 4" />
    </svg>
  );
}

function IconSearch({ size = 14 }: { size?: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      <circle cx="11" cy="11" r="8" />
      <path d="m21 21-4.3-4.3" />
    </svg>
  );
}

function formatTimeSec(iso: string | null | undefined): string {
  if (!iso) return '--:--:--';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  return d.toLocaleTimeString('vi-VN', {
    hour12: false,
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}

function formatTimeMs(iso: string | null | undefined): string {
  if (!iso) return '--:--:--.---';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  const hms = formatTimeSec(iso);
  const ms = String(d.getMilliseconds()).padStart(3, '0');
  return `${hms}.${ms}`;
}

function formatShortTime(iso: string | null | undefined): string {
  if (!iso) return '--:--';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  return d.toLocaleTimeString('vi-VN', {
    hour12: false,
    hour: '2-digit',
    minute: '2-digit',
  });
}

function formatSessionCode(code: string | null | undefined, sessionId: number): string {
  if (!code) return `#${sessionId}`;
  return code.startsWith('#') ? code : `#${code}`;
}

function formatSessionTimeRange(item: IoTLiveChargingItem): string {
  const start = item.scheduledStartTime ? formatShortTime(item.scheduledStartTime) : null;
  const end = item.endedAt
    ? formatShortTime(item.endedAt)
    : item.scheduledEndTime
      ? formatShortTime(item.scheduledEndTime)
      : null;

  if (start && end) return `${start} - ${end}`;
  if (start) return `${start} - --:--`;
  if (end) return `--:-- - ${end}`;
  return '--:--';
}

function getBatteryTone(level: number | null): 'low' | 'mid' | 'high' {
  if (level === null || level < 25) return 'low';
  if (level < 60) return 'mid';
  return 'high';
}

function isCriticalEventType(eventType: string): boolean {
  return (
    eventType === 'BATTERY_CRITICAL' ||
    eventType === 'CHARGING_POINT_FAULT' ||
    eventType === 'VEHICLE_BREAKDOWN'
  );
}

function getProcessingVariant(status: string): 'applied' | 'pending' | 'error' {
  if (status === 'APPLIED') return 'applied';
  if (status === 'IGNORED' || status === 'PENDING' || status === 'QUEUED') return 'pending';
  return 'error';
}

function formatPayloadValue(value: unknown): string {
  if (value === null || value === undefined) return 'null';
  if (typeof value === 'string' || typeof value === 'number' || typeof value === 'boolean') {
    return String(value);
  }
  return JSON.stringify(value);
}

function buildSemanticPayloadBadges(
  payload: Record<string, unknown>,
  source: string,
): SemanticPayloadBadge[] {
  const badges: SemanticPayloadBadge[] = [];

  if (payload.batteryLevel !== undefined && payload.batteryLevel !== null && payload.batteryLevel !== '') {
    badges.push({
      key: 'batteryLevel',
      text: `Pin ${formatPayloadValue(payload.batteryLevel)}%`,
    });
  }

  if (payload.sessionId !== undefined && payload.sessionId !== null && payload.sessionId !== '') {
    badges.push({
      key: 'sessionId',
      text: `Phiên #${formatPayloadValue(payload.sessionId)}`,
    });
  }

  if (payload.reason !== undefined && payload.reason !== null && payload.reason !== '') {
    const rawReason = formatPayloadValue(payload.reason);
    badges.push({
      key: 'reason',
      text: REASON_LABELS[rawReason] ?? rawReason,
    });
  }

  if (payload.pointCode !== undefined && payload.pointCode !== null && payload.pointCode !== '') {
    badges.push({
      key: 'pointCode',
      text: `Cổng ${formatPayloadValue(payload.pointCode)}`,
    });
  }

  if (payload.hubCode !== undefined && payload.hubCode !== null && payload.hubCode !== '') {
    badges.push({
      key: 'hubCode',
      text: formatPayloadValue(payload.hubCode),
    });
  }

  if (source) {
    badges.push({
      key: 'source',
      text: source,
    });
  }

  return badges;
}

export default function IoTMonitorPage() {
  const [data, setData] = useState<IoTFeedResponse | null>(null);
  const [isLive, setIsLive] = useState<boolean>(true);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [isRefreshing, setIsRefreshing] = useState<boolean>(false);
  const [errorMsg, setErrorMsg] = useState<string>('');
  const [serverClock, setServerClock] = useState<string>('--:--:--');

  const [eventTypeFilter, setEventTypeFilter] = useState<EventTypeFilter>('');
  const [deviceTypeFilter, setDeviceTypeFilter] = useState<DeviceTypeFilter>('');
  const [deviceCodeInput, setDeviceCodeInput] = useState<string>('');
  const [debouncedDeviceCode, setDebouncedDeviceCode] = useState<string>('');
  const [eventTypeCounts, setEventTypeCounts] = useState<Record<string, number>>({});

  const [newEventIds, setNewEventIds] = useState<Set<number>>(() => new Set());
  const seenEventIdsRef = useRef<Set<number>>(new Set());
  const hasInitializedRef = useRef<boolean>(false);
  const activeRequestRef = useRef<AbortController | null>(null);

  useEffect(() => {
    const timer = window.setTimeout(() => {
      setDebouncedDeviceCode(deviceCodeInput.trim());
    }, 200);
    return () => window.clearTimeout(timer);
  }, [deviceCodeInput]);

  const fetchFeed = useCallback(
    async (manual: boolean = false) => {
      if (activeRequestRef.current) {
        activeRequestRef.current.abort();
      }
      const controller = new AbortController();
      activeRequestRef.current = controller;

      if (manual) {
        setIsRefreshing(true);
      }

      const params = new URLSearchParams();
      params.set('limit', String(DEFAULT_LIMIT));
      if (deviceTypeFilter) params.set('deviceType', deviceTypeFilter);
      if (eventTypeFilter) params.set('eventType', eventTypeFilter);
      if (debouncedDeviceCode) params.set('deviceCode', debouncedDeviceCode);

      try {
        const res = await fetch(`/api/v1/iot-monitor/feed?${params.toString()}`, {
          method: 'GET',
          headers: { Accept: 'application/json' },
          signal: controller.signal,
        });

        if (!res.ok) {
          throw new Error(`HTTP ${res.status}: Không thể tải luồng dữ liệu IoT.`);
        }

        const payload = (await res.json()) as IoTFeedResponse;
        if (controller.signal.aborted) return;

        const incomingIds = payload.events.map(ev => ev.id);
        if (hasInitializedRef.current) {
          const freshIds = new Set<number>();
          for (const id of incomingIds) {
            if (!seenEventIdsRef.current.has(id)) {
              freshIds.add(id);
            }
          }
          setNewEventIds(freshIds);
        } else {
          hasInitializedRef.current = true;
          setNewEventIds(new Set());
        }

        for (const id of incomingIds) {
          seenEventIdsRef.current.add(id);
        }
        if (seenEventIdsRef.current.size > 600) {
          seenEventIdsRef.current = new Set<number>(incomingIds);
        }

        if (!eventTypeFilter) {
          const counts: Record<string, number> = { '': payload.events.length };
          for (const ev of payload.events) {
            counts[ev.eventType] = (counts[ev.eventType] ?? 0) + 1;
          }
          setEventTypeCounts(counts);
        }

        setData(payload);
        setErrorMsg('');
        setServerClock(formatTimeSec(payload.serverTime || new Date().toISOString()));
      } catch (err) {
        if (err instanceof Error && err.name === 'AbortError') return;
        setErrorMsg(err instanceof Error ? err.message : 'Mất kết nối tới luồng telemetry IoT.');
      } finally {
        if (activeRequestRef.current === controller) {
          activeRequestRef.current = null;
        }
        setIsLoading(false);
        setIsRefreshing(false);
      }
    },
    [deviceTypeFilter, eventTypeFilter, debouncedDeviceCode],
  );

  useEffect(() => {
    void fetchFeed(false);

    if (!isLive) {
      return () => {
        activeRequestRef.current?.abort();
      };
    }

    const intervalId = window.setInterval(() => {
      void fetchFeed(false);
    }, POLL_INTERVAL_MS);

    return () => {
      window.clearInterval(intervalId);
      activeRequestRef.current?.abort();
    };
  }, [fetchFeed, isLive]);

  const summary = data?.summary ?? {
    totalEvents: 0,
    activeCharging: 0,
    scheduledCharging: 0,
    queuedCharging: 0,
    connectedPorts: 0,
  };

  const liveChargingList = useMemo(() => data?.liveCharging ?? [], [data]);
  const eventList = useMemo(() => data?.events ?? [], [data]);
  const modeLabel = (data?.mode || 'STANDARD').toUpperCase();
  const iotTickSec = data?.iotTickIntervalSec ?? 1;
  const hubScanSec = data?.hubScanIntervalSec ?? 30;

  return (
    <div className="iot-noc-root">
      <header className="iot-topbar">
        <div className="iot-topbar-inner">
          <div className="iot-brand-block">
            <div className="iot-brand-emblem" aria-hidden="true">
              <IconRadio size={18} />
            </div>
            <div className="iot-brand-copy">
              <h1>SEMHub IoT Telemetry Monitor</h1>
              <p className="iot-subtitle">
                Giám sát gói tin phần cứng &amp; tiến trình sạc thời gian thực
              </p>
            </div>
          </div>

          <div className="iot-topbar-right">
            <span
              className={`iot-live-pill iot-mono ${isLive ? 'live' : 'paused'}`}
              role="status"
            >
              <span className="iot-live-dot" />
              {isLive ? 'LIVE · 1s' : 'TẠM DỪNG'}
            </span>

            <div className="iot-meta-chips">
              <span className="iot-sys-chip iot-mono">{modeLabel}</span>
              <span
                className={`iot-sys-chip iot-mono ${
                  data?.simulatorActive ? 'is-sim-on' : 'is-sim-off'
                }`}
                title={
                  data?.simulatorActive
                    ? 'Bộ mô phỏng phần cứng IoT đang hoạt động'
                    : 'Bộ mô phỏng phần cứng đang tắt'
                }
              >
                <span className="iot-chip-dot" />
                IoT: {iotTickSec}s (+1%)
              </span>
              <span className="iot-sys-chip iot-mono">Dò Hub: {hubScanSec}s</span>
              <span
                className="iot-sys-chip iot-mono iot-clock-chip"
                title="Đồng hồ máy chủ Telemetry"
              >
                <IconClock size={12} />
                {serverClock}
              </span>
            </div>

            <div className="iot-topbar-actions">
              <button
                type="button"
                onClick={() => setIsLive(prev => !prev)}
                className={`iot-icon-btn ${!isLive ? 'is-paused' : ''}`}
                title={isLive ? 'Tạm dừng luồng tự động' : 'Tiếp tục luồng tự động'}
                aria-label={isLive ? 'Tạm dừng luồng tự động' : 'Tiếp tục luồng tự động'}
              >
                {isLive ? <IconPause size={14} /> : <IconPlay size={14} />}
                <span>{isLive ? 'Tạm dừng' : 'Tiếp tục'}</span>
              </button>
              <button
                type="button"
                onClick={() => void fetchFeed(true)}
                disabled={isRefreshing}
                className="iot-icon-btn primary"
                title="Làm mới ngay lập tức"
                aria-label="Làm mới ngay lập tức"
              >
                <IconRefresh size={14} className={isRefreshing ? 'iot-spin' : ''} />
                <span>Làm mới</span>
              </button>
            </div>
          </div>
        </div>
      </header>

      <main className="iot-noc-container">
        {errorMsg && (
          <div className="iot-error-banner" role="alert">
            <span className="iot-error-text">
              <IconAlertTriangle size={16} />
              <strong>Lỗi kết nối Telemetry:</strong> {errorMsg}
            </span>
            <button
              type="button"
              onClick={() => void fetchFeed(true)}
              className="iot-icon-btn"
            >
              Thử lại
            </button>
          </div>
        )}

        {/* 4-Card KPI Strip */}
        <section className="iot-kpi-grid" aria-label="Tổng quan tín hiệu IoT">
          <div className="iot-kpi-card">
            <div className="iot-kpi-head">
              <span>Tổng gói tin</span>
              <span className="iot-kpi-icon">
                <IconRadio size={15} />
              </span>
            </div>
            <div className="iot-kpi-val iot-mono">
              {summary.totalEvents.toLocaleString('vi-VN')}
            </div>
            <div className="iot-kpi-sub">Tín hiệu phần cứng tiếp nhận</div>
          </div>

          <div className="iot-kpi-card">
            <div className="iot-kpi-head">
              <span>Đang sạc (Active)</span>
              <span className="iot-kpi-icon">
                <IconCharging size={15} />
              </span>
            </div>
            <div className="iot-kpi-val iot-mono">{summary.activeCharging}</div>
            <div className="iot-kpi-sub">Phiên nạp điện trực tiếp</div>
          </div>

          <div className="iot-kpi-card">
            <div className="iot-kpi-head">
              <span>Lên lịch / Hàng chờ</span>
              <span className="iot-kpi-icon">
                <IconClock size={15} />
              </span>
            </div>
            <div className="iot-kpi-val iot-mono">
              {summary.scheduledCharging}
              <span className="iot-kpi-sep">/</span>
              <span className="iot-kpi-secondary">{summary.queuedCharging}</span>
            </div>
            <div className="iot-kpi-sub">
              <span>Lên lịch: {summary.scheduledCharging}</span>
              <span>·</span>
              <span>Chờ cổng: {summary.queuedCharging}</span>
            </div>
          </div>

          <div className="iot-kpi-card">
            <div className="iot-kpi-head">
              <span>Cổng đang cắm cáp</span>
              <span className="iot-kpi-icon">
                <IconPlug size={15} />
              </span>
            </div>
            <div className="iot-kpi-val iot-mono">{summary.connectedPorts}</div>
            <div className="iot-kpi-sub">Trạng thái tiếp xúc vật lý ON</div>
          </div>
        </section>

        {/* Section 1: Tiến trình Sạc & Pin Thời Gian Thực (Table Format) */}
        <section className="iot-panel" aria-label="Tiến trình sạc và pin thời gian thực">
          <div className="iot-panel-header">
            <div className="iot-panel-title-group">
              <span className="iot-panel-icon">
                <IconCharging size={15} />
              </span>
              <h2>Tiến trình Sạc &amp; Pin Thời Gian Thực</h2>
              <span className="iot-count-chip iot-mono">{liveChargingList.length} phiên</span>
            </div>
            <span className="iot-panel-meta iot-mono">
              Nhịp cập nhật {iotTickSec}s · Poll 1000ms
            </span>
          </div>

          <div className="iot-table-scroll iot-charging-table-wrap">
            <table className="iot-table iot-charging-table">
              <thead>
                <tr>
                  <th>Mã phiên</th>
                  <th>Phương tiện</th>
                  <th>Vị trí</th>
                  <th>Mức Pin</th>
                  <th>Cáp sạc</th>
                  <th>Trạng thái</th>
                  <th>Nguồn yêu cầu</th>
                  <th>Thời gian</th>
                </tr>
              </thead>
              <tbody>
                {isLoading && !data ? (
                  <tr>
                    <td colSpan={8} className="iot-empty-cell">
                      Đang thiết lập kết nối luồng sạc thời gian thực...
                    </td>
                  </tr>
                ) : liveChargingList.length === 0 ? (
                  <tr>
                    <td colSpan={8} className="iot-empty-cell">
                      <div className="iot-empty-inline">
                        <IconCharging size={18} />
                        <span>
                          Chưa có phiên sạc hoạt động — các xe đang sạc, đã lên lịch hoặc mới hoàn
                          tất sẽ hiển thị tại đây.
                        </span>
                      </div>
                    </td>
                  </tr>
                ) : (
                  liveChargingList.map(item => {
                    const hasBattery = item.batteryLevel !== null;
                    const batteryPct = Math.max(0, Math.min(100, item.batteryLevel ?? 0));
                    const batteryTone = getBatteryTone(item.batteryLevel);
                    const statusMeta = SESSION_STATUS_META[item.status] ?? {
                      label: item.status,
                      variant: 'neutral',
                    };
                    const sourceLabel =
                      REQUEST_SOURCE_LABELS[item.requestSource] ?? item.requestSource;
                    const terminationLabel = item.terminationReason
                      ? TERMINATION_LABELS[item.terminationReason] ?? item.terminationReason
                      : null;

                    return (
                      <tr key={item.sessionId}>
                        <td className="iot-mono iot-session-code-cell">
                          {formatSessionCode(item.code, item.sessionId)}
                        </td>

                        <td>
                          <span className="iot-vehicle-tag iot-mono">
                            <IconCar size={13} />
                            <span>{item.vehicleCode}</span>
                          </span>
                        </td>

                        <td title={item.hubName}>
                          <div className="iot-location-cell iot-mono">
                            <span className="iot-location-hub">{item.hubCode}</span>
                            {item.pointCode ? (
                              <>
                                <IconArrowRight size={11} className="iot-location-arrow" />
                                <span className="iot-location-port">{item.pointCode}</span>
                              </>
                            ) : (
                              <span className="iot-location-pending">· Chờ phân cổng</span>
                            )}
                          </div>
                        </td>

                        <td>
                          <div
                            className="iot-battery-cell"
                            role="progressbar"
                            aria-valuenow={hasBattery ? batteryPct : undefined}
                            aria-valuemin={0}
                            aria-valuemax={100}
                            aria-label={`Mức pin ${hasBattery ? `${batteryPct}%` : 'không xác định'}`}
                          >
                            <div className="iot-mini-track">
                              <div
                                className={`iot-mini-fill tone-${batteryTone}`}
                                style={{ width: `${hasBattery ? batteryPct : 0}%` }}
                              />
                            </div>
                            <span className={`iot-battery-pct iot-mono tone-${batteryTone}`}>
                              {hasBattery ? `${batteryPct}%` : 'N/A'}
                            </span>
                          </div>
                        </td>

                        <td>
                          <span
                            className={`iot-cable-tag ${
                              item.cableConnected ? 'connected' : 'disconnected'
                            }`}
                          >
                            <IconPlug size={12} />
                            <span>{item.cableConnected ? 'Đã cắm' : 'Chưa cắm'}</span>
                          </span>
                        </td>

                        <td>
                          <span className={`iot-status-badge status-${statusMeta.variant}`}>
                            {statusMeta.label}
                          </span>
                        </td>

                        <td>
                          <span className="iot-source-tag">{sourceLabel}</span>
                        </td>

                        <td
                          className="iot-mono iot-window-cell"
                          title={terminationLabel ?? undefined}
                        >
                          <span>{formatSessionTimeRange(item)}</span>
                          {terminationLabel && (
                            <span className="iot-termination-note">{terminationLabel}</span>
                          )}
                        </td>
                      </tr>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>
        </section>

        {/* Section 2: Dòng Gói Tin IoT Bắn Về */}
        <section className="iot-panel" aria-label="Dòng gói tin IoT bắn về">
          <div className="iot-panel-header">
            <div className="iot-panel-title-group">
              <span className="iot-panel-icon">
                <IconRadio size={15} />
              </span>
              <h2>Dòng Gói Tin IoT Bắn Về</h2>
              <span className="iot-count-chip iot-mono">{eventList.length} bản ghi</span>
            </div>
            <span className="iot-panel-meta iot-mono">
              Hiển thị tối đa {DEFAULT_LIMIT} gói gần nhất
            </span>
          </div>

          <div className="iot-toolbar">
            <div className="iot-pill-row" role="group" aria-label="Lọc theo loại sự kiện">
              {EVENT_TYPE_PILLS.map(pill => {
                const count =
                  pill.value === ''
                    ? eventTypeCounts[''] ?? eventList.length
                    : eventTypeCounts[pill.value];
                const isSelected = eventTypeFilter === pill.value;
                return (
                  <button
                    key={pill.label}
                    type="button"
                    onClick={() => setEventTypeFilter(pill.value)}
                    className={`iot-filter-pill iot-mono ${isSelected ? 'active' : ''}`}
                  >
                    <span>{pill.label}</span>
                    {count !== undefined && count > 0 && (
                      <span className="iot-pill-count">{count}</span>
                    )}
                  </button>
                );
              })}
            </div>

            <div className="iot-search-controls">
              <select
                aria-label="Lọc theo loại thiết bị"
                value={deviceTypeFilter}
                onChange={e => setDeviceTypeFilter(e.target.value as DeviceTypeFilter)}
                className="iot-select iot-mono"
              >
                {DEVICE_TYPE_OPTIONS.map(opt => (
                  <option key={opt.label} value={opt.value}>
                    {opt.label}
                  </option>
                ))}
              </select>

              <div className="iot-search-box">
                <span className="iot-search-icon" aria-hidden="true">
                  <IconSearch size={14} />
                </span>
                <input
                  type="text"
                  value={deviceCodeInput}
                  onChange={e => setDeviceCodeInput(e.target.value)}
                  placeholder="Tìm mã xe, cổng, Hub..."
                  aria-label="Tìm mã xe, cổng, Hub"
                  className="iot-input iot-mono"
                />
                {deviceCodeInput && (
                  <button
                    type="button"
                    onClick={() => setDeviceCodeInput('')}
                    className="iot-clear-btn"
                    title="Xóa từ khóa"
                    aria-label="Xóa từ khóa"
                  >
                    ✕
                  </button>
                )}
              </div>
            </div>
          </div>

          <div className="iot-table-scroll">
            <table className="iot-table">
              <thead>
                <tr>
                  <th>Thời gian</th>
                  <th>Thiết bị</th>
                  <th>Loại sự kiện</th>
                  <th>Trạng thái</th>
                  <th>Dữ liệu đo (Payload)</th>
                </tr>
              </thead>
              <tbody>
                {isLoading && !data ? (
                  <tr>
                    <td colSpan={5} className="iot-empty-cell">
                      Đang nạp nhật ký gói tin IoT...
                    </td>
                  </tr>
                ) : eventList.length === 0 ? (
                  <tr>
                    <td colSpan={5} className="iot-empty-cell">
                      Không có gói tin IoT nào khớp bộ lọc hiện tại.
                    </td>
                  </tr>
                ) : (
                  eventList.map(ev => {
                    const isNew = newEventIds.has(ev.id);
                    const isCritical = isCriticalEventType(ev.eventType);
                    const procVariant = getProcessingVariant(ev.processingStatus);
                    const payloadObj = ev.payload ?? {};
                    const badges = buildSemanticPayloadBadges(payloadObj, ev.source);
                    const rawJson = JSON.stringify(payloadObj);

                    return (
                      <tr key={ev.id} className={isNew ? 'iot-row-new' : undefined}>
                        <td
                          className="iot-mono iot-time-cell"
                          title={formatTimeMs(ev.occurredAt)}
                        >
                          {formatTimeSec(ev.occurredAt)}
                        </td>
                        <td>
                          <div className="iot-device-cell">
                            <span className="iot-device-code iot-mono">{ev.deviceCode}</span>
                            <span className="iot-device-type-tag iot-mono">{ev.deviceType}</span>
                          </div>
                        </td>
                        <td>
                          <span
                            className={`iot-event-tag iot-mono ${
                              isCritical ? 'is-critical' : ''
                            }`}
                          >
                            {ev.eventType}
                          </span>
                        </td>
                        <td>
                          <span
                            className={`iot-proc-badge iot-mono proc-${procVariant}`}
                          >
                            {ev.processingStatus}
                          </span>
                        </td>
                        <td>
                          <div className="iot-payload-wrap">
                            {badges.length > 0 && (
                              <div className="iot-payload-chips">
                                {badges.map(badge => (
                                  <span
                                    key={badge.key}
                                    className="iot-semantic-badge iot-mono"
                                  >
                                    {badge.text}
                                  </span>
                                ))}
                              </div>
                            )}
                            <div className="iot-payload-raw iot-mono" title={rawJson}>
                              {rawJson}
                            </div>
                          </div>
                        </td>
                      </tr>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>
        </section>
      </main>
    </div>
  );
}

export { IoTMonitorPage };
