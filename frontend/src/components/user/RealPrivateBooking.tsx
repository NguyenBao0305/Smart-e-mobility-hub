import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { ApiClient } from '../../api/client';
import { Link } from 'react-router-dom';
import {
  IconAlertTriangle,
  IconBattery,
  IconCharging,
  IconClock,
  IconMapPin,
  IconParking,
  IconPlug,
  IconRefresh,
  IconScooter
} from '../common/Icons';

const api = new ApiClient();

type Vehicle = {
  id: number;
  code: string;
  licensePlate?: string | null;
  vehicleType?: string;
  hubId?: number | null;
  hubName?: string | null;
  batteryLevel?: number | null;
  status?: string;
  resourceVersion: number;
  allocationVersion: number;
};

type VehicleTypeOption = {
  id: number;
  code: string;
  name: string;
  batteryCapacityKwh?: number;
};

const FALLBACK_VEHICLE_TYPES: VehicleTypeOption[] = [
  { id: 2, code: 'E_SCOOTER', name: 'Xe máy điện', batteryCapacityKwh: 3.5 },
  { id: 1, code: 'E_BIKE', name: 'Xe đạp điện', batteryCapacityKwh: 1.2 }
];

type Hub = {
  id: number;
  code: string;
  name: string;
};

type Option = {
  id: number;
  code: string;
  status: string;
  resourceVersion: number;
  allocationVersion: number;
};

type UserInfo = {
  fullName: string;
  role: string;
  email?: string;
};

type Reservation = {
  id: number;
  code: string;
  type: string;
  status: string;
  hubId?: number;
  hubName: string;
  vehicleId?: number | null;
  parkingSpaceId?: number | null;
  startsAt: string;
  endsAt: string;
  expiresAt: string;
  version: number;
  vehicleCode?: string | null;
  parkingSpaceCode?: string | null;
};

type ChargingSession = {
  id: number;
  sessionId?: number;
  hubId: number;
  vehicleId: number;
  chargingPointId: number | null;
  code: string;
  vehicleCode: string;
  hubCode: string;
  pointCode: string | null;
  status: string;
  batteryAtRequest: number | null;
  currentBatteryLevel?: number | null;
  requestSource?: string;
  version: number;
  scheduledStartTime: string | null;
  scheduledEndTime: string | null;
};

function toLocalInputString(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

export function RealPrivateBooking() {
  const [currentUser, setCurrentUser] = useState<UserInfo | null>(null);
  const [vehicles, setVehicles] = useState<Vehicle[]>([]);
  const [hubs, setHubs] = useState<Hub[]>([]);
  const [reservations, setReservations] = useState<Reservation[]>([]);
  const [chargingSessions, setChargingSessions] = useState<ChargingSession[]>([]);
  const [vehicle, setVehicle] = useState('');
  const [hub, setHub] = useState('');
  const [start, setStart] = useState('');
  const [end, setEnd] = useState('');
  const [kind, setKind] = useState<'parking' | 'charging'>('charging');
  const [options, setOptions] = useState<Option[]>([]);
  const [queried, setQueried] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(false);
  const [actionBusyKey, setActionBusyKey] = useState<string | null>(null);
  const [scheduleTab, setScheduleTab] = useState<'charging' | 'parking'>('charging');
  const [vehicleTypes, setVehicleTypes] = useState<VehicleTypeOption[]>(FALLBACK_VEHICLE_TYPES);
  const [isRegisterModalOpen, setIsRegisterModalOpen] = useState(false);
  const [regCode, setRegCode] = useState('');
  const [regPlate, setRegPlate] = useState('');
  const [regTypeId, setRegTypeId] = useState('2');
  const [regBattery, setRegBattery] = useState(100);
  const [regBusy, setRegBusy] = useState(false);
  const [regError, setRegError] = useState('');
  const pollingInFlight = useRef(false);

  const isOwner = currentUser?.role === 'PrivateEVOwner';

  const refreshOwnerData = useCallback(async () => {
    const [v, r, s] = await Promise.all([
      api.request<Vehicle[]>('/catalog/my-vehicles').catch(() => []),
      api.request<{ items: Reservation[] }>('/reservations/history').catch(() => ({ items: [] })),
      api.request<{ items: ChargingSession[] }>('/charging/sessions').catch(() => ({ items: [] }))
    ]);
    setVehicles(v);
    setReservations(r.items || []);
    setChargingSessions(s.items || []);
  }, []);

  useEffect(() => {
    Promise.all([
      api.request<UserInfo>('/users/me'),
      api.request<Vehicle[]>('/catalog/my-vehicles').catch(() => []),
      api.request<Hub[]>('/catalog/hubs'),
      api.request<{ items: Reservation[] }>('/reservations/history').catch(() => ({ items: [] })),
      api.request<{ items: ChargingSession[] }>('/charging/sessions').catch(() => ({ items: [] })),
      api.request<VehicleTypeOption[]>('/catalog/vehicle-types').catch(() => [])
    ])
      .then(([u, v, h, r, s, vt]) => {
        setCurrentUser(u);
        setVehicles(v);
        setHubs(h);
        setReservations(r.items || []);
        setChargingSessions(s.items || []);
        const twoWheelers = (vt || []).filter(
          t => t.code === 'E_SCOOTER' || t.code === 'E_BIKE'
        );
        if (twoWheelers.length > 0) {
          setVehicleTypes(twoWheelers);
          const preferred = twoWheelers.find(t => t.code === 'E_SCOOTER') || twoWheelers[0];
          setRegTypeId(String(preferred.id));
        }
        if (v.length > 0) setVehicle(prev => prev || String(v[0].id));
        if (h.length > 0) setHub(prev => prev || String(h[0].id));
      })
      .catch(e => setError(e.message));
  }, []);

  const privateParkingReservations = reservations.filter(r => r.type === 'PRIVATE_PARKING_ADVANCE');
  const activePrivateParkingReservation = privateParkingReservations.find(
    r => r.status === 'Active' || r.status === 'Confirmed'
  );
  const hasActiveParkingReservation = Boolean(activePrivateParkingReservation);
  const ownedVehicleIds = new Set(vehicles.map(v => v.id));
  const privateChargingSessions = chargingSessions.filter(
    s => s.requestSource === 'PRIVATE_ADVANCE' || ownedVehicleIds.has(s.vehicleId)
  );
  const activePrivateChargingSession = privateChargingSessions.find(
    s =>
      s.status === 'Scheduled' ||
      s.status === 'Active' ||
      s.status === 'Queued' ||
      s.status === 'Paused' ||
      s.status === 'PendingApproval'
  );
  const hasActiveChargingSession = Boolean(activePrivateChargingSession);

  const shouldPoll =
    isOwner &&
    (privateParkingReservations.some(r => r.status === 'Active' || r.status === 'Confirmed') ||
      privateChargingSessions.some(s => s.status === 'Active' || s.status === 'Scheduled'));

  useEffect(() => {
    if (!shouldPoll) return;
    const timer = window.setInterval(async () => {
      if (pollingInFlight.current) return;
      pollingInFlight.current = true;
      try {
        await refreshOwnerData();
      } finally {
        pollingInFlight.current = false;
      }
    }, 2500);
    return () => window.clearInterval(timer);
  }, [shouldPoll, refreshOwnerData]);

  function applyQuickPreset(offsetMinutes: number, durationMinutes: number) {
    const now = new Date();
    const sDate = new Date(now.getTime() + offsetMinutes * 60000);
    const eDate = new Date(sDate.getTime() + durationMinutes * 60000);
    setStart(toLocalInputString(sDate));
    setEnd(toLocalInputString(eDate));
    setQueried(false);
  }

  function times() {
    return {
      startTime: new Date(start).toISOString(),
      endTime: new Date(end).toISOString()
    };
  }

  async function search(e: FormEvent) {
    e.preventDefault();
    if (kind === 'charging' && hasActiveChargingSession) {
      setError('Bạn đang có 1 lịch sạc chưa kết thúc. Vui lòng hoàn tất hoặc hủy lịch sạc hiện tại trước khi đặt lịch mới.');
      return;
    }
    if (kind === 'parking' && hasActiveParkingReservation) {
      setError('Bạn đang có 1 lượt đặt chỗ đỗ chưa kết thúc. Vui lòng hoàn tất hoặc hủy trước khi đặt mới.');
      return;
    }
    setBusy(true);
    setError('');
    setNotice('');
    setQueried(false);
    try {
      const t = times();
      const found =
        kind === 'parking'
          ? await api.request<Option[]>('/reservations/parking/options', {
            query: { vehicleId: Number(vehicle), hubId: Number(hub), ...t }
          })
          : await api.request<Option[]>('/charging/schedules/options', {
            method: 'POST',
            body: { vehicleId: Number(vehicle), hubId: Number(hub), ...t }
          });
      setOptions(found);
      setQueried(true);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể tra cứu.');
    } finally {
      setBusy(false);
    }
  }

  async function book(option: Option) {
    if (kind === 'charging' && hasActiveChargingSession) {
      setError('Bạn đang có 1 lịch sạc chưa kết thúc. Vui lòng hoàn tất hoặc hủy lịch sạc hiện tại trước khi đặt lịch mới.');
      return;
    }
    if (kind === 'parking' && hasActiveParkingReservation) {
      setError('Bạn đang có 1 lượt đặt chỗ đỗ chưa kết thúc. Vui lòng hoàn tất hoặc hủy trước khi đặt mới.');
      return;
    }
    setBusy(true);
    setError('');
    setNotice('');
    try {
      const t = times();
      const body = {
        commandId: crypto.randomUUID(),
        vehicleId: Number(vehicle),
        ...t,
        expectedResourceVersion: option.resourceVersion,
        expectedAllocationVersion: option.allocationVersion
      };
      if (kind === 'parking') {
        await api.request('/reservations/parking/advance', {
          method: 'POST',
          body: { ...body, parkingSpaceId: option.id }
        });
        setScheduleTab('parking');
      } else {
        const v = vehicles.find(x => String(x.id) === vehicle);
        if (!v) throw new Error('Không tìm thấy xe.');
        await api.request('/charging/schedules', {
          method: 'POST',
          body: {
            ...body,
            hubId: Number(hub),
            chargingPointId: option.id,
            versions: [
              {
                resourceType: 'VEHICLE',
                resourceId: v.id,
                expectedResourceVersion: v.resourceVersion,
                expectedAllocationVersion: v.allocationVersion
              },
              {
                resourceType: 'CHARGING_POINT',
                resourceId: option.id,
                expectedResourceVersion: option.resourceVersion,
                expectedAllocationVersion: option.allocationVersion
              }
            ]
          }
        });
        setScheduleTab('charging');
      }
      setOptions([]);
      setQueried(false);
      await refreshOwnerData();
      setNotice('Đặt lịch thành công!');
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể đặt lịch.');
    } finally {
      setBusy(false);
    }
  }

  async function runOwnerAction(key: string, fn: () => Promise<void>) {
    setActionBusyKey(key);
    setError('');
    setNotice('');
    try {
      await fn();
      await refreshOwnerData();
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Thao tác thất bại.');
    } finally {
      setActionBusyKey(null);
    }
  }

  function checkInParking(r: Reservation) {
    return runOwnerAction(`res-checkin-${r.id}`, async () => {
      await api.request(`/reservations/${r.id}/check-in`, {
        method: 'POST',
        body: { commandId: crypto.randomUUID(), expectedVersion: r.version }
      });
      setNotice(`Đã nhận chỗ ${r.code}`);
    });
  }

  function checkOutParking(r: Reservation) {
    if (!window.confirm(`Trả chỗ đỗ ${r.code}?`)) return;
    return runOwnerAction(`res-checkout-${r.id}`, async () => {
      await api.request(`/reservations/${r.id}/check-out`, {
        method: 'POST',
        body: { commandId: crypto.randomUUID(), expectedVersion: r.version }
      });
      setNotice(`Đã trả chỗ ${r.code}`);
    });
  }

  function fallbackParking(r: Reservation) {
    if (!window.confirm(`Đổi ô đỗ dự phòng cho đơn ${r.code}?`)) return;
    return runOwnerAction(`res-fallback-${r.id}`, async () => {
      await api.request(`/reservations/${r.id}/fallback`, { method: 'POST' });
      setNotice(`Đã đổi ô dự phòng ${r.code}`);
    });
  }

  function cancelParking(r: Reservation) {
    if (!window.confirm(`Hủy đặt chỗ ${r.code}?`)) return;
    return runOwnerAction(`res-cancel-${r.id}`, async () => {
      await api.request(`/reservations/${r.id}/cancel`, {
        method: 'POST',
        body: { commandId: crypto.randomUUID(), expectedVersion: r.version }
      });
      setNotice(`Đã hủy ${r.code}`);
    });
  }

  function checkInCharging(s: ChargingSession) {
    return runOwnerAction(`chg-checkin-${s.id}`, async () => {
      await api.request(`/charging/sessions/${s.id}/check-in`, {
        method: 'POST',
        body: { commandId: crypto.randomUUID(), expectedVersion: s.version }
      });
      setNotice(`Đang sạc xe ${s.vehicleCode}`);
    });
  }

  function cancelCharging(s: ChargingSession) {
    if (!window.confirm(`Hủy lịch sạc #${s.id}?`)) return;
    return runOwnerAction(`chg-cancel-${s.id}`, async () => {
      await api.request(`/charging/sessions/${s.id}/cancel`, {
        method: 'POST',
        body: { commandId: crypto.randomUUID(), expectedVersion: s.version }
      });
      setNotice(`Đã hủy lịch sạc #${s.id}`);
    });
  }

  function formatSlotRange(s: string, e: string) {
    try {
      const sTime = new Date(s).toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit', hour12: false });
      const eTime = new Date(e).toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit', hour12: false });
      return `${sTime} – ${eTime}`;
    } catch {
      return `${s} – ${e}`;
    }
  }

  function renderParkingStatusBadge(status: string) {
    switch (status) {
      case 'Confirmed': return <span className="m-pill m-pill-green">Đã đặt</span>;
      case 'Active': return <span className="m-pill m-pill-blue">Đang đỗ</span>;
      case 'Completed': return <span className="m-pill m-pill-neutral">Hoàn tất</span>;
      case 'Cancelled': return <span className="m-pill m-pill-neutral">Đã hủy</span>;
      case 'Expired': return <span className="m-pill m-pill-red">Quá hạn</span>;
      default: return <span className="m-pill m-pill-neutral">{status}</span>;
    }
  }

  function renderChargingStatusBadge(status: string) {
    switch (status) {
      case 'Scheduled': return <span className="m-pill m-pill-blue">Đã đặt</span>;
      case 'Active': return <span className="m-pill m-pill-green">Đang sạc</span>;
      case 'Completed': return <span className="m-pill m-pill-neutral">Xong</span>;
      case 'Cancelled': return <span className="m-pill m-pill-neutral">Đã hủy</span>;
      case 'Expired': return <span className="m-pill m-pill-red">Quá hạn</span>;
      case 'Queued': return <span className="m-pill m-pill-amber">Chờ</span>;
      case 'Paused': return <span className="m-pill m-pill-amber">Tạm dừng</span>;
      default: return <span className="m-pill m-pill-neutral">{status}</span>;
    }
  }

  function openRegisterModal() {
    setRegCode('');
    setRegPlate('');
    setRegBattery(100);
    setRegError('');
    if (!regTypeId && vehicleTypes.length > 0) {
      setRegTypeId(String(vehicleTypes[0].id));
    }
    setIsRegisterModalOpen(true);
  }

  async function submitRegisterVehicle(e: FormEvent) {
    e.preventDefault();
    const trimmedCode = regCode.trim();
    const trimmedPlate = regPlate.trim();
    if (!trimmedCode || !trimmedPlate) {
      setRegError('Vui lòng nhập đầy đủ mã xe và biển số xe / số khung.');
      return;
    }
    setRegBusy(true);
    setRegError('');
    setError('');
    setNotice('');
    try {
      const created = await api.request<Vehicle>('/catalog/my-vehicles', {
        method: 'POST',
        body: {
          code: trimmedCode,
          licensePlate: trimmedPlate,
          vehicleTypeId: Number(regTypeId),
          initialBatteryLevel: Number(regBattery)
        }
      });
      await refreshOwnerData();
      setVehicle(String(created.id));
      setQueried(false);
      setIsRegisterModalOpen(false);
      setNotice(`Đã đăng ký xe ${created.code} (${created.licensePlate || trimmedPlate}) thành công!`);
    } catch (err) {
      setRegError(err instanceof Error ? err.message : 'Không thể đăng ký xe cá nhân.');
    } finally {
      setRegBusy(false);
    }
  }

  const anyBusy = busy || actionBusyKey !== null;

  return (
    <div className="m-stack">
      {!isOwner && currentUser && (
        <div className="m-alert m-alert-info">
          <IconAlertTriangle size={15} />
          <span>
            Dành riêng cho Chủ xe cá nhân · <Link to="/student/catalog" style={{ fontWeight: 700, color: 'inherit' }}>Thuê xe chung →</Link>
          </span>
        </div>
      )}

      {/* 2-Wheeler Private EV Garage */}
      {isOwner && (
        <div className="m-section-block">
          <div className="m-ev-garage-header">
            <h2 className="m-ev-garage-title">Xe điện cá nhân ({vehicles.length})</h2>
            <button
              type="button"
              className="m-btn-primary m-garage-add-btn"
              onClick={openRegisterModal}
            >
              + Đăng ký xe mới
            </button>
          </div>

          {vehicles.length === 0 ? (
            <div className="m-empty-box">Chưa có xe cá nhân đăng ký</div>
          ) : (
            <div className="m-ev-garage">
              {vehicles.map(v => {
                const pct = v.batteryLevel != null ? Math.max(0, Math.min(100, v.batteryLevel)) : 0;
                const isSelected = vehicle === String(v.id);
                return (
                  <button
                    key={v.id}
                    type="button"
                    onClick={() => {
                      setVehicle(String(v.id));
                      setQueried(false);
                    }}
                    className={`m-ev-hero-card ${isSelected ? 'selected' : ''}`}
                  >
                    <div className="m-ev-hero-top">
                      <div className="m-ev-identity">
                        <span className="m-ev-icon-wrap"><IconScooter size={20} /></span>
                        <div>
                          <div className="m-ev-code-row">
                            <span className="m-ev-code">{v.code}</span>
                            <span className="m-ev-plate">{v.licensePlate || 'Chưa gán biển'}</span>
                          </div>
                          <div className="m-ev-type">{v.vehicleType || 'Xe điện cá nhân'}</div>
                        </div>
                      </div>
                      <span className={`m-ev-status-pill ${v.status === 'Available' ? 'ready' : ''}`}>
                        {v.status === 'Available' ? 'Sẵn sàng' : v.status || 'Active'}
                      </span>
                    </div>

                    <div className="m-ev-battery-row">
                      <div className="m-ev-battery-big">
                        <IconBattery size={20} />
                        <span>{v.batteryLevel != null ? `${v.batteryLevel}%` : '--'}</span>
                      </div>
                      <span className="m-ev-location-pill">
                        <IconMapPin size={12} /> {v.hubName || 'Ngoài khuôn viên'}
                      </span>
                    </div>

                    <div className="m-ev-energy-track">
                      <div
                        className={`m-ev-energy-fill ${pct >= 60 ? 'high' : pct >= 25 ? 'mid' : 'low'}`}
                        style={{ width: `${pct}%` }}
                      />
                    </div>
                  </button>
                );
              })}
            </div>
          )}
        </div>
      )}

      {error && <div className="m-alert m-alert-error" role="alert">{error}</div>}
      {notice && <div className="m-alert m-alert-success" role="status">{notice}</div>}

      {/* Quick Booking Form */}
      <form onSubmit={search} className="m-card m-booking-box">
        <div className="m-segmented" role="tablist">
          <button
            type="button"
            className={`m-seg-btn ${kind === 'charging' ? 'active' : ''}`}
            onClick={() => {
              setKind('charging');
              setQueried(false);
              setOptions([]);
            }}
          >
            <IconCharging size={14} /> Đặt lịch sạc
          </button>
          <button
            type="button"
            className={`m-seg-btn ${kind === 'parking' ? 'active' : ''}`}
            onClick={() => {
              setKind('parking');
              setQueried(false);
              setOptions([]);
            }}
          >
            <IconParking size={14} /> Đặt chỗ đỗ
          </button>
        </div>

        {kind === 'charging' && activePrivateChargingSession && (
          <div className="m-alert m-alert-warning" role="alert" style={{ marginBottom: 16 }}>
            <strong>Bạn đang có 1 lịch sạc chưa kết thúc:</strong> Mã{' '}
            <code>{activePrivateChargingSession.code || `#${activePrivateChargingSession.id}`}</code>
            {activePrivateChargingSession.pointCode ? ` (Cổng ${activePrivateChargingSession.pointCode})` : ''}
            {activePrivateChargingSession.hubCode ? ` tại ${activePrivateChargingSession.hubCode}` : ''}
            {' '}— Trạng thái:{' '}
            <span style={{ fontWeight: 600 }}>
              {activePrivateChargingSession.status === 'Active'
                ? 'Đang sạc pin'
                : activePrivateChargingSession.status === 'Scheduled'
                  ? 'Đã đặt trước'
                  : activePrivateChargingSession.status === 'Queued'
                    ? 'Đang chờ lượt'
                    : activePrivateChargingSession.status === 'Paused'
                      ? 'Đang tạm dừng'
                      : activePrivateChargingSession.status === 'PendingApproval'
                        ? 'Chờ phê duyệt'
                        : activePrivateChargingSession.status}
            </span>.
            <div style={{ marginTop: 4, fontSize: '0.85rem' }}>
              Quy tắc hệ thống: Mỗi xe cá nhân chỉ được đặt tối đa 1 lịch sạc tại một thời điểm. Vui lòng hoàn tất hoặc hủy lịch sạc hiện tại trước khi đặt lịch mới.
            </div>
          </div>
        )}

        {kind === 'parking' && activePrivateParkingReservation && (
          <div className="m-alert m-alert-warning" role="alert" style={{ marginBottom: 16 }}>
            <strong>Bạn đang có 1 lượt đặt chỗ đỗ chưa kết thúc:</strong> Mã{' '}
            <code>{activePrivateParkingReservation.code}</code>
            {activePrivateParkingReservation.parkingSpaceCode ? ` (Ô ${activePrivateParkingReservation.parkingSpaceCode})` : ''}
            {activePrivateParkingReservation.hubName ? ` tại ${activePrivateParkingReservation.hubName}` : ''}
            {' '}— Trạng thái:{' '}
            <span style={{ fontWeight: 600 }}>
              {activePrivateParkingReservation.status === 'Active' ? 'Đang đỗ xe' : 'Đã xác nhận (Chờ nhận)'}
            </span>.
            <div style={{ marginTop: 4, fontSize: '0.85rem' }}>
              Quy tắc hệ thống: Mỗi xe cá nhân chỉ được đặt tối đa 1 chỗ đỗ tại một thời điểm. Vui lòng nhận chỗ và trả chỗ (hoặc hủy đơn) trước khi đặt lượt mới.
            </div>
          </div>
        )}

        <div className="m-form-grid-2">
          <label className="m-field">
            <span className="m-field-label">Xe</span>
            <select
              required
              disabled={!isOwner || vehicles.length === 0}
              value={vehicle}
              onChange={e => {
                setVehicle(e.target.value);
                setQueried(false);
              }}
            >
              <option value="">{vehicles.length === 0 ? 'Chưa có xe' : 'Chọn xe'}</option>
              {vehicles.map(v => (
                <option key={v.id} value={v.id}>{v.code}</option>
              ))}
            </select>
          </label>

          <label className="m-field">
            <span className="m-field-label">Trạm Hub</span>
            <select
              required
              value={hub}
              onChange={e => {
                setHub(e.target.value);
                setQueried(false);
              }}
            >
              <option value="">Chọn Hub</option>
              {hubs.map(h => (
                <option key={h.id} value={h.id}>{h.code} · {h.name}</option>
              ))}
            </select>
          </label>
        </div>

        {/* Quick Time Slot Presets */}
        <div className="m-preset-row">
          <span className="m-preset-label"><IconClock size={12} /> Nhanh:</span>
          <button type="button" className="m-preset-pill" onClick={() => applyQuickPreset(15, 60)}>
            +15p · 1h
          </button>
          <button type="button" className="m-preset-pill" onClick={() => applyQuickPreset(30, 120)}>
            +30p · 2h
          </button>
          <button type="button" className="m-preset-pill" onClick={() => applyQuickPreset(60, 180)}>
            +1h · 3h
          </button>
        </div>

        <div className="m-form-grid-2">
          <label className="m-field">
            <span className="m-field-label">Bắt đầu</span>
            <input
              type="datetime-local"
              required
              value={start}
              onChange={e => {
                setStart(e.target.value);
                setQueried(false);
              }}
            />
          </label>
          <label className="m-field">
            <span className="m-field-label">Kết thúc</span>
            <input
              type="datetime-local"
              required
              value={end}
              onChange={e => {
                setEnd(e.target.value);
                setQueried(false);
              }}
            />
          </label>
        </div>

        <button
          type="submit"
          className="m-btn-primary m-btn-block"
          disabled={
            anyBusy ||
            !isOwner ||
            vehicles.length === 0 ||
            (kind === 'parking' && hasActiveParkingReservation) ||
            (kind === 'charging' && hasActiveChargingSession)
          }
          title={
            kind === 'parking' && hasActiveParkingReservation
              ? 'Bạn đang có lượt đặt chỗ đỗ chưa kết thúc. Vui lòng trả chỗ trước khi đặt lượt mới.'
              : kind === 'charging' && hasActiveChargingSession
                ? 'Bạn đang có lịch sạc chưa kết thúc. Vui lòng hoàn tất hoặc hủy lịch sạc hiện tại trước khi đặt lịch mới.'
                : undefined
          }
        >
          {busy
            ? 'Đang tìm...'
            : kind === 'parking' && hasActiveParkingReservation
              ? 'Đang có 1 chỗ đỗ chưa kết thúc'
              : kind === 'charging' && hasActiveChargingSession
                ? 'Đang có 1 lịch sạc chưa kết thúc'
                : 'Tìm khung trống'}
        </button>

        {queried && options.length === 0 && (
          <div className="m-role-hint">Không có vị trí trống trong khung giờ này</div>
        )}

        {queried && options.length > 0 && (
          <div className="m-options-list">
            {options.map(o => (
              <div className="m-option-row" key={o.id}>
                <div>
                  <div className="m-option-code">{o.code}</div>
                  <div className="m-option-time">{formatSlotRange(start, end)}</div>
                </div>
                <button
                  type="button"
                  className="m-btn-success"
                  disabled={
                    anyBusy ||
                    !isOwner ||
                    (kind === 'parking' && hasActiveParkingReservation) ||
                    (kind === 'charging' && hasActiveChargingSession)
                  }
                  onClick={() => book(o)}
                >
                  Đặt ngay
                </button>
              </div>
            ))}
          </div>
        )}
      </form>

      {/* Schedules List */}
      {isOwner && (
        <div className="m-section-block">
          <div className="m-segmented" role="tablist">
            <button
              type="button"
              className={`m-seg-btn ${scheduleTab === 'charging' ? 'active' : ''}`}
              onClick={() => setScheduleTab('charging')}
            >
              <IconCharging size={14} /> Lịch sạc ({privateChargingSessions.length})
            </button>
            <button
              type="button"
              className={`m-seg-btn ${scheduleTab === 'parking' ? 'active' : ''}`}
              onClick={() => setScheduleTab('parking')}
            >
              <IconParking size={14} /> Chỗ đỗ ({privateParkingReservations.length})
            </button>
          </div>

          {scheduleTab === 'charging' && (
            privateChargingSessions.length === 0 ? (
              <div className="m-empty-box">Chưa có lịch sạc</div>
            ) : (
              <div className="m-stack-sm">
                {privateChargingSessions.map(s => {
                  const liveBattery = s.currentBatteryLevel ?? s.batteryAtRequest;
                  const pct = liveBattery != null ? Math.max(0, Math.min(100, liveBattery)) : 0;
                  const openTimeLabel =
                    s.scheduledStartTime && Date.now() < new Date(s.scheduledStartTime).getTime()
                      ? new Date(s.scheduledStartTime).toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit', hour12: false })
                      : null;

                  return (
                    <div key={s.id} className="m-schedule-card">
                      <div className="m-schedule-top">
                        <div className="m-schedule-id">
                          <strong>{s.vehicleCode}</strong>
                          <span className="m-pill m-pill-neutral">#{s.id}</span>
                        </div>
                        {renderChargingStatusBadge(s.status)}
                      </div>

                      <div className="m-schedule-meta">
                        <span>{s.hubCode}</span>
                        <span>·</span>
                        <span><IconPlug size={12} /> {s.pointCode || 'Chờ cổng'}</span>
                        <span>·</span>
                        <span><IconBattery size={12} /> {liveBattery != null ? `${liveBattery}%` : '--'}</span>
                      </div>

                      {s.scheduledStartTime && s.scheduledEndTime && (
                        <div className="m-schedule-time">
                          <IconClock size={12} /> {formatSlotRange(s.scheduledStartTime, s.scheduledEndTime)}
                        </div>
                      )}

                      {s.status === 'Active' && (
                        <div className="m-charging-progress-box">
                          <div className="m-charging-progress-head">
                            <span>Đang nạp pin</span>
                            <strong>{pct}%</strong>
                          </div>
                          <div className="m-mini-progress">
                            <div className="m-mini-progress-fill good" style={{ width: `${pct}%` }} />
                          </div>
                        </div>
                      )}

                      {s.status === 'Scheduled' && (
                        <div className="m-schedule-actions">
                          <button
                            type="button"
                            className="m-btn-success"
                            disabled={anyBusy}
                            onClick={() => checkInCharging(s)}
                          >
                            {actionBusyKey === `chg-checkin-${s.id}` ? '...' : openTimeLabel ? `Nhận sạc (${openTimeLabel})` : 'Nhận sạc'}
                          </button>
                          <button
                            type="button"
                            className="m-btn-danger-outline"
                            disabled={anyBusy}
                            onClick={() => cancelCharging(s)}
                          >
                            Hủy
                          </button>
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            )
          )}

          {scheduleTab === 'parking' && (
            privateParkingReservations.length === 0 ? (
              <div className="m-empty-box">Chưa có lịch đặt chỗ</div>
            ) : (
              <div className="m-stack-sm">
                {privateParkingReservations.map(r => {
                  const notStartedYet = Boolean(r.startsAt && Date.now() < new Date(r.startsAt).getTime());
                  const openTimeLabel = notStartedYet
                    ? new Date(r.startsAt).toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit', hour12: false })
                    : null;

                  return (
                    <div key={r.id} className="m-schedule-card">
                      <div className="m-schedule-top">
                        <div className="m-schedule-id">
                          <strong>{r.parkingSpaceCode || (r.parkingSpaceId ? `Ô #${r.parkingSpaceId}` : r.code)}</strong>
                          <span className="m-pill m-pill-neutral">{r.code}</span>
                        </div>
                        {renderParkingStatusBadge(r.status)}
                      </div>

                      <div className="m-schedule-meta">
                        <span><IconMapPin size={12} /> {r.hubName}</span>
                        {r.vehicleCode && <><span>·</span><span>{r.vehicleCode}</span></>}
                      </div>

                      <div className="m-schedule-time">
                        <IconClock size={12} /> {formatSlotRange(r.startsAt, r.endsAt)}
                      </div>

                      {r.status === 'Confirmed' && (
                        <div className="m-schedule-actions">
                          <button
                            type="button"
                            className="m-btn-success"
                            disabled={anyBusy || notStartedYet}
                            title={notStartedYet ? 'Chưa đến giờ nhận chỗ đỗ' : undefined}
                            onClick={() => checkInParking(r)}
                          >
                            {actionBusyKey === `res-checkin-${r.id}`
                              ? '...'
                              : notStartedYet && openTimeLabel
                                ? `Nhận chỗ (${openTimeLabel})`
                                : 'Nhận chỗ'}
                          </button>
                          <button
                            type="button"
                            className="m-btn-outline"
                            disabled={anyBusy}
                            onClick={() => fallbackParking(r)}
                          >
                            <IconRefresh size={13} /> Đổi ô
                          </button>
                          <button
                            type="button"
                            className="m-btn-danger-outline"
                            disabled={anyBusy}
                            onClick={() => cancelParking(r)}
                          >
                            Hủy
                          </button>
                        </div>
                      )}

                      {r.status === 'Active' && (
                        <div className="m-schedule-actions">
                          <button
                            type="button"
                            className="m-btn-danger"
                            disabled={anyBusy}
                            onClick={() => checkOutParking(r)}
                          >
                            {actionBusyKey === `res-checkout-${r.id}` ? '...' : 'Trả chỗ'}
                          </button>
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            )
          )}
        </div>
      )}

      {/* Modal Đăng ký xe điện cá nhân (UC27) */}
      {isOwner && isRegisterModalOpen && (
        <div
          className="m-modal-overlay"
          role="presentation"
          onClick={() => {
            if (!regBusy) setIsRegisterModalOpen(false);
          }}
        >
          <div
            className="m-modal-card"
            role="dialog"
            aria-modal="true"
            aria-labelledby="reg-ev-modal-title"
            onClick={e => e.stopPropagation()}
          >
            <div className="m-modal-head">
              <div className="m-modal-title-wrap">
                <span className="m-ev-icon-wrap"><IconScooter size={20} /></span>
                <h3 id="reg-ev-modal-title" className="m-modal-title">
                  Đăng ký xe điện cá nhân
                </h3>
              </div>
              <button
                type="button"
                className="m-modal-close"
                disabled={regBusy}
                aria-label="Đóng"
                onClick={() => setIsRegisterModalOpen(false)}
              >
                ×
              </button>
            </div>

            {regError && (
              <div className="m-alert m-alert-error" role="alert" style={{ marginBottom: 12 }}>
                {regError}
              </div>
            )}

            <form onSubmit={submitRegisterVehicle} className="m-modal-form">
              <label className="m-field">
                <span className="m-field-label">Mã xe</span>
                <input
                  required
                  maxLength={30}
                  placeholder="VD: PEV-BIKE-01"
                  value={regCode}
                  onChange={e => setRegCode(e.target.value)}
                />
              </label>

              <label className="m-field">
                <span className="m-field-label">Biển số xe / Số khung</span>
                <input
                  required
                  maxLength={30}
                  placeholder="VD: 59X3-123.45"
                  value={regPlate}
                  onChange={e => setRegPlate(e.target.value)}
                />
              </label>

              <label className="m-field">
                <span className="m-field-label">Loại xe</span>
                <select
                  required
                  value={regTypeId}
                  onChange={e => setRegTypeId(e.target.value)}
                >
                  {vehicleTypes.map(t => (
                    <option key={t.id} value={t.id}>
                      {t.name} ({t.code}{t.batteryCapacityKwh ? ` - ${t.batteryCapacityKwh} kWh` : ''})
                    </option>
                  ))}
                </select>
              </label>

              <div className="m-field">
                <span className="m-field-label">Mức pin hiện tại (%)</span>
                <div className="m-range-row">
                  <input
                    type="range"
                    min={0}
                    max={100}
                    value={regBattery}
                    onChange={e => setRegBattery(Number(e.target.value))}
                  />
                  <input
                    type="number"
                    min={0}
                    max={100}
                    required
                    className="m-range-number"
                    value={regBattery}
                    onChange={e => {
                      const val = Math.max(0, Math.min(100, Number(e.target.value) || 0));
                      setRegBattery(val);
                    }}
                  />
                </div>
              </div>

              <div className="m-modal-actions">
                <button
                  type="button"
                  className="m-btn-outline"
                  disabled={regBusy}
                  onClick={() => {
                    setRegError('');
                    setIsRegisterModalOpen(false);
                  }}
                >
                  Hủy
                </button>
                <button
                  type="submit"
                  className="m-btn-primary"
                  disabled={regBusy}
                >
                  {regBusy ? 'Đang đăng ký...' : 'Xác nhận đăng ký'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}
