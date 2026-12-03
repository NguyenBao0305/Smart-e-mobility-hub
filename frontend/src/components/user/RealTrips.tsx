import {useEffect, useRef, useState} from 'react';
import {Link} from 'react-router-dom';
import {ApiClient} from '../../api/client';
import {
  IconAlertTriangle,
  IconArrowRight,
  IconBattery,
  IconCar,
  IconCharging,
  IconCheckCircle,
  IconClock,
  IconKey,
  IconLock,
  IconMapPin,
  IconParking
} from '../common/Icons';

const api = new ApiClient();

type Reservation = {
  id: number;
  code: string;
  status: string;
  type: string;
  vehicleId: number | null;
  hubId: number | null;
  hubName: string | null;
  parkingSpaceId: number | null;
  parkingSpaceCode?: string | null;
  version: number;
};

type Trip = {
  id: number;
  code: string;
  status: string;
  vehicleCode: string;
  vehicleId: number;
  batteryLevel?: number | null;
  startHub: string;
  endHub: string | null;
  startedAt: string | null;
  endedAt: string | null;
  version: number;
  vehicleResourceVersion: number;
  autoChargingError: string | null;
};

type Hub = {
  id: number;
  code: string;
  name: string;
};

type Space = {
  id: number;
  code: string;
  resourceVersion: number;
  allocationVersion: number;
};

type Availability = {
  availableParkingSpaces: Space[];
};

type Page<T> = {
  items: T[];
};

export function RealTrips({historyOnly = false}: {historyOnly?: boolean}) {
  const [reservations, setReservations] = useState<Reservation[]>([]);
  const [trips, setTrips] = useState<Trip[]>([]);
  const [hubs, setHubs] = useState<Hub[]>([]);

  const [hub, setHub] = useState('');
  const [space, setSpace] = useState('');
  const [options, setOptions] = useState<Space[]>([]);
  const [vehicleCodes, setVehicleCodes] = useState<Record<number, string>>({});

  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(false);
  const [, setTick] = useState(0);

  const keys = useRef<Record<string, string>>({});
  const pollingTrips = useRef(false);

  useEffect(() => {
    const timer = setInterval(() => setTick(t => t + 1), 1000);
    return () => clearInterval(timer);
  }, []);

  const activeTripCount = trips.filter(t => t.status === 'Active').length;
  const hasActiveTrip = activeTripCount > 0;

  useEffect(() => {
    if (historyOnly || !hasActiveTrip) return;
    const timer = window.setInterval(async () => {
      if (pollingTrips.current) return;
      pollingTrips.current = true;
      try {
        const t = await api.request<Page<Trip>>('/trips/history');
        setTrips(t.items || []);
      } catch {
        // Ignore transient polling errors
      } finally {
        pollingTrips.current = false;
      }
    }, 2000);
    return () => window.clearInterval(timer);
  }, [historyOnly, hasActiveTrip]);

  async function load() {
    const me = await api.request<{role: string}>('/users/me');
    const [r, h] = await Promise.all([
      api.request<Page<Reservation>>('/reservations/history'),
      api.request<Hub[]>('/catalog/hubs')
    ]);
    const resItems = r.items || [];
    setReservations(resItems);
    setHubs(h || []);

    const userParkingRes = resItems.find(item => item.status === 'Confirmed' && item.type === 'PARKING_IMMEDIATE');
    if (userParkingRes && userParkingRes.hubId) {
      setHub(String(userParkingRes.hubId));
      if (userParkingRes.parkingSpaceId) {
        setSpace(String(userParkingRes.parkingSpaceId));
      }
    } else {
      setHub(old => old || String(h[0]?.id || ''));
    }

    const pending = resItems.filter(item => item.status === 'Confirmed' && item.type === 'VEHICLE_IMMEDIATE' && item.vehicleId);
    for (const item of pending) {
      if (item.vehicleId) {
        api.request<{code: string}>(`/catalog/vehicles/${item.vehicleId}/detail`)
          .then(v => {
            if (v && v.code) {
              setVehicleCodes(prev => ({...prev, [item.id]: v.code}));
            }
          })
          .catch(() => {});
      }
    }

    if (['Student', 'PrivateEVOwner'].includes(me.role)) {
      const t = await api.request<Page<Trip>>('/trips/history');
      setTrips(t.items || []);
    } else {
      setTrips([]);
    }
  }

  useEffect(() => {
    load().catch(e => setError(e.message));
  }, []);

  const reservedParking = reservations.find(r => r.status === 'Confirmed' && r.type === 'PARKING_IMMEDIATE');

  useEffect(() => {
    const targetHubId = reservedParking?.hubId ? String(reservedParking.hubId) : hub;
    if (!targetHubId) return;
    if (reservedParking?.hubId && hub !== String(reservedParking.hubId)) {
      setHub(String(reservedParking.hubId));
    }
    const c = new AbortController();
    api.request<Availability>(`/catalog/hubs/${targetHubId}/availability`, {signal: c.signal})
      .then(x => {
        const spacesList = x.availableParkingSpaces || [];
        setOptions(spacesList);
        const lockedSpace = reservedParking?.parkingSpaceId
          ? spacesList.find(s => s.id === reservedParking.parkingSpaceId)
          : spacesList.find(s => s.code.includes('⭐') || s.code.includes('Đã giữ'));
        if (reservedParking && lockedSpace) {
          setSpace(String(lockedSpace.id));
        } else if (reservedParking?.parkingSpaceId) {
          setSpace(String(reservedParking.parkingSpaceId));
        } else {
          const myReservedSlot = spacesList.find(s => s.code.includes('⭐') || s.code.includes('Đã giữ'));
          if (myReservedSlot) {
            setSpace(String(myReservedSlot.id));
          } else {
            setSpace(prev =>
              prev && spacesList.some(s => String(s.id) === prev)
                ? prev
                : String(spacesList[0]?.id || '')
            );
          }
        }
      })
      .catch(e => {
        if (e.name !== 'AbortError') setError(e.message);
      });
    return () => c.abort();
  }, [hub, activeTripCount, reservedParking?.hubId, reservedParking?.parkingSpaceId]);

  async function pickup(r: Reservation) {
    if (!r.vehicleId) return;
    setBusy(true);
    setError('');
    setNotice('');
    const key = `pickup-${r.id}`;
    const commandId = keys.current[key] || crypto.randomUUID();
    keys.current[key] = commandId;

    try {
      const vehicle = await api.request<{resourceVersion: number}>(`/catalog/vehicles/${r.vehicleId}/detail`);
      await api.request('/trips/pickup', {
        method: 'POST',
        body: {
          commandId,
          reservationId: r.id,
          vehicleCode: vehicleCodes[r.id] || '',
          expectedReservationVersion: r.version,
          expectedResourceVersion: vehicle.resourceVersion
        }
      });
      delete keys.current[key];
      await load();
      setNotice('Đã mở khóa xe!');
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể nhận xe.');
    } finally {
      setBusy(false);
    }
  }

  async function giveBack(t: Trip) {
    const targetHubId = reservedParking?.hubId ? String(reservedParking.hubId) : hub;
    const targetSpaceId = reservedParking?.parkingSpaceId ? String(reservedParking.parkingSpaceId) : space;
    if (!targetHubId || !targetSpaceId) return;

    setBusy(true);
    setError('');
    setNotice('');
    const key = `return-${t.id}`;
    const commandId = keys.current[key] || crypto.randomUUID();
    keys.current[key] = commandId;

    try {
      const vDetail = await api.request<{resourceVersion: number}>(`/catalog/vehicles/${t.vehicleId}/detail`);
      const freshAvail = await api.request<Availability>(`/catalog/hubs/${targetHubId}/availability`);
      const freshP =
        freshAvail.availableParkingSpaces?.find(x => String(x.id) === targetSpaceId) ||
        options.find(x => String(x.id) === targetSpaceId);
      if (!freshP) {
        throw new Error('Không tìm thấy thông tin ô đỗ đích đã giữ. Vui lòng làm mới trang.');
      }

      const result = await api.request<Trip>('/trips/return', {
        method: 'POST',
        body: {
          commandId,
          tripId: t.id,
          destinationHubId: Number(targetHubId),
          parkingSpaceId: freshP.id,
          expectedTripVersion: t.version,
          expectedResourceVersion: vDetail.resourceVersion,
          expectedParkingVersion: freshP.resourceVersion,
          expectedParkingAllocationVersion: freshP.allocationVersion
        }
      });
      delete keys.current[key];
      await load();
      const cleanSpaceCode = freshP.code.replace(/\s*⭐.*$/, '').trim();
      setNotice(
        result.autoChargingError
          ? `Đã trả vào ô ${cleanSpaceCode}. ${result.autoChargingError}`
          : `Đã trả xe vào ô ${cleanSpaceCode}`
      );
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể trả xe.');
    } finally {
      setBusy(false);
    }
  }

  function formatDigitalTimer(startedAt: string | null, endedAt: string | null) {
    if (!startedAt) return '00:00';
    const startMs = new Date(startedAt).getTime();
    const endMs = endedAt ? new Date(endedAt).getTime() : Date.now();
    const diffSecs = Math.max(0, Math.floor((endMs - startMs) / 1000));
    const hrs = Math.floor(diffSecs / 3600);
    const mins = Math.floor((diffSecs % 3600) / 60);
    const secs = diffSecs % 60;
    const pad = (n: number) => String(n).padStart(2, '0');
    return hrs > 0 ? `${pad(hrs)}:${pad(mins)}:${pad(secs)}` : `${pad(mins)}:${pad(secs)}`;
  }

  const pendingPickups = !historyOnly
    ? reservations.filter(r => r.status === 'Confirmed' && r.type === 'VEHICLE_IMMEDIATE')
    : [];
  const activeTrips = trips.filter(t => t.status === 'Active');
  const pastTrips = trips.filter(t => t.status !== 'Active');

  const reservedSpaceFromOptions = reservedParking?.parkingSpaceId
    ? options.find(o => o.id === reservedParking.parkingSpaceId)
    : options.find(o => o.code.includes('⭐') || o.code.includes('Đã giữ'));
  const reservedSpaceCode =
    reservedParking?.parkingSpaceCode ||
    (reservedSpaceFromOptions ? reservedSpaceFromOptions.code.replace(/\s*⭐.*$/, '').trim() : '') ||
    (reservedParking?.parkingSpaceId ? `#${reservedParking.parkingSpaceId}` : reservedParking?.code || '');
  const reservedHubName =
    reservedParking?.hubName ||
    hubs.find(h => h.id === reservedParking?.hubId)?.name ||
    'Hub đã chọn';
  const effectiveHubId = reservedParking?.hubId ? String(reservedParking.hubId) : hub;
  const effectiveSpaceId = reservedParking?.parkingSpaceId ? String(reservedParking.parkingSpaceId) : space;

  return (
    <div className="m-stack">
      {error && <div className="m-alert m-alert-error" role="alert">{error}</div>}
      {notice && <div className="m-alert m-alert-success" role="status">{notice}</div>}

      {/* Phiếu đặt xe chờ mở khóa */}
      {pendingPickups.map(r => (
        <div key={r.id} className="m-pickup-card">
          <div className="m-pickup-head">
            <span className="m-pill m-pill-green"><IconKey size={12} /> Chờ nhận xe</span>
            <span className="m-mono-code">{r.code}</span>
          </div>
          <div className="m-pickup-form">
            <input
              placeholder="Mã xe (VD: E-023)"
              value={vehicleCodes[r.id] || ''}
              onChange={e => setVehicleCodes({...vehicleCodes, [r.id]: e.target.value})}
            />
            <button
              type="button"
              className="m-btn-primary"
              disabled={busy || !vehicleCodes[r.id]}
              onClick={() => pickup(r)}
            >
              {busy ? '...' : 'Mở khóa xe'}
            </button>
          </div>
        </div>
      ))}

      {/* Chuyến đi đang chạy — Grab/Be Style */}
      {!historyOnly && activeTrips.map(t => {
        const level = t.batteryLevel;
        const pct = level != null ? Math.max(0, Math.min(100, level)) : 0;
        const batTone = level == null ? 'na' : level < 25 ? 'low' : level < 60 ? 'medium' : 'good';

        return (
          <div key={t.id} className="m-active-trip-hero">
            <div className="m-trip-hero-top">
              <div className="m-live-badge">
                <span className="m-live-dot" />
                <span>Đang di chuyển</span>
              </div>
              <span className="m-trip-vehicle-tag">
                <IconCar size={13} /> {t.vehicleCode}
              </span>
            </div>

            <div className="m-trip-metrics">
              <div className="m-trip-timer-block">
                <div className="m-trip-timer">{formatDigitalTimer(t.startedAt, t.endedAt)}</div>
                <div className="m-trip-sublabel">Thời gian chạy · {t.code}</div>
              </div>

              <div className="m-trip-battery-block">
                <div className={`m-trip-battery-val ${batTone}`}>
                  <IconBattery size={18} />
                  <span>{level ?? '--'}%</span>
                </div>
                <div className="m-mini-progress">
                  <div className={`m-mini-progress-fill ${batTone}`} style={{width: `${pct}%`}} />
                </div>
              </div>
            </div>

            <div className="m-trip-route-strip">
              <IconMapPin size={14} />
              <strong>{t.startHub}</strong>
              <IconArrowRight size={13} />
              <span>{hubs.find(h => String(h.id) === effectiveHubId)?.code || 'Hub trả'}</span>
            </div>

            {reservedParking ? (
              <div className="m-reserved-slot-pill">
                <IconCheckCircle size={13} />
                <span style={{display: 'inline-flex', alignItems: 'center', gap: 4}}>
                  <IconLock size={12} /> Ô đỗ đích bắt buộc: {reservedSpaceCode} tại {reservedHubName}
                </span>
              </div>
            ) : (
              <>
                <div className="m-return-picker">
                  <label>
                    <span>Hub trả xe</span>
                    <select value={hub} onChange={e => setHub(e.target.value)}>
                      {hubs.map(h => (
                        <option key={h.id} value={h.id}>{h.code} · {h.name}</option>
                      ))}
                    </select>
                  </label>

                  <label>
                    <span>Ô đỗ ({options.length})</span>
                    <select
                      value={space}
                      onChange={e => setSpace(e.target.value)}
                      disabled={options.length === 0}
                    >
                      {options.length === 0 ? (
                        <option value="">Hết chỗ</option>
                      ) : (
                        options.map(p => (
                          <option key={p.id} value={p.id}>{p.code}</option>
                        ))
                      )}
                    </select>
                  </label>
                </div>

                {options.length === 0 && (
                  <div className="m-alert m-alert-error" style={{margin: 0}}>
                    <IconAlertTriangle size={14} /> Hub này hết ô đỗ. Chọn Hub khác.
                  </div>
                )}
              </>
            )}

            <div className="m-trip-hero-actions">
              <Link to="/student/charging" className="m-btn-outline m-trip-charge-link">
                <IconCharging size={16} /> Sạc xe
              </Link>
              <button
                type="button"
                className="m-btn-success m-trip-return-btn"
                disabled={busy || !effectiveSpaceId}
                onClick={() => giveBack(t)}
              >
                <IconParking size={16} />
                <span>
                  {busy
                    ? 'Đang trả...'
                    : reservedParking
                      ? `Trả xe vào ô ${reservedSpaceCode}`
                      : 'Trả xe'}
                </span>
              </button>
            </div>
          </div>
        );
      })}

      {/* Lịch sử chuyến đi */}
      {!historyOnly && activeTrips.length === 0 && pendingPickups.length === 0 && (
        <div className="m-empty-box">
          <span>Chưa có chuyến đi đang chạy</span>
          <Link to="/student/catalog" className="m-btn-primary" style={{textDecoration: 'none'}}>
            Thuê xe ngay
          </Link>
        </div>
      )}

      {pastTrips.length > 0 && (
        <div className="m-section-block">
          <div className="m-section-title">
            <IconClock size={14} />
            <span>{historyOnly ? 'Lịch sử chuyến đi' : 'Chuyến gần đây'}</span>
          </div>
          <div className="m-stack-sm">
            {pastTrips.map(t => (
              <div key={t.id} className="m-history-item">
                <div className="m-history-top">
                  <div className="m-history-left">
                    <span className="m-vehicle-code-sm">{t.vehicleCode}</span>
                    <span className="m-pill m-pill-neutral">{t.code}</span>
                  </div>
                  <span className="m-history-dur">{formatDigitalTimer(t.startedAt, t.endedAt)}</span>
                </div>
                <div className="m-history-route">
                  <span>{t.startHub}</span>
                  <IconArrowRight size={12} />
                  <span>{t.endHub || '--'}</span>
                  {t.startedAt && (
                    <span className="m-history-date">· {new Date(t.startedAt).toLocaleDateString('vi-VN')}</span>
                  )}
                </div>
                {t.autoChargingError && (
                  <div className="m-history-warn"><IconAlertTriangle size={12} /> {t.autoChargingError}</div>
                )}
              </div>
            ))}
          </div>
        </div>
      )}

      {historyOnly && pastTrips.length === 0 && activeTrips.length === 0 && (
        <div className="m-empty-box">Chưa có lịch sử chuyến đi</div>
      )}
    </div>
  );
}
