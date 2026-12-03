import {useEffect, useRef, useState, type FormEvent} from 'react';
import {Link} from 'react-router-dom';
import {ApiClient} from '../../api/client';
import {formatMmSs} from '../../utils/statusLabels';
import {
  IconBattery,
  IconBike,
  IconCar,
  IconClock,
  IconMapPin,
  IconOverview,
  IconRefresh
} from '../common/Icons';
import {JourneyMap} from './JourneyMap';

const api = new ApiClient();

type Vehicle = {
  id: number;
  code: string;
  vehicleType: string;
  hubId: number | null;
  hubName: string | null;
  batteryLevel: number | null;
  observedAt: string | null;
  resourceVersion: number;
  allocationVersion: number;
};

type Page = {
  items: Vehicle[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
};

type HubOption = {
  id: number;
  code: string;
  name: string;
  location: string;
};

interface RealCatalogProps {
  currentUser?: {
    fullName: string;
    role: string;
    email?: string;
  } | null;
}

const TYPE_FILTERS = [
  {value: '', label: 'Tất cả'},
  {value: 'E_SCOOTER', label: 'Xe máy'},
  {value: 'E_BIKE', label: 'Xe đạp'}
];

export function RealCatalog({currentUser}: RealCatalogProps) {
  const [activeTab, setActiveTab] = useState<'journey' | 'catalog'>('journey');

  const [keyword, setKeyword] = useState('');
  const [selectedHub, setSelectedHub] = useState('');
  const [selectedType, setSelectedType] = useState('');

  const [submittedKeyword, setSubmittedKeyword] = useState('');
  const [submittedHub, setSubmittedHub] = useState('');
  const [submittedType, setSubmittedType] = useState('');

  const [hubs, setHubs] = useState<HubOption[]>([]);
  const [page, setPage] = useState(0);
  const [data, setData] = useState<Page | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [reserving, setReserving] = useState<number | null>(null);
  const [reloadTrigger, setReloadTrigger] = useState(0);
  const [activeHold, setActiveHold] = useState<{
    id?: number;
    code: string;
    type?: string;
    status?: string;
    vehicleCode?: string | null;
    expiresAt: string;
  } | null>(null);
  const [nowMs, setNowMs] = useState(() => Date.now());

  const pending = useRef<Record<number, string>>({});

  useEffect(() => {
    if (!currentUser || !['Student', 'PrivateEVOwner'].includes(currentUser.role)) {
      setActiveHold(null);
      return;
    }
    const controller = new AbortController();
    api.request<{
      items: {
        id?: number;
        code: string;
        type?: string;
        status?: string;
        vehicleCode?: string | null;
        expiresAt?: string;
      }[];
    }>('/reservations/history', {
      query: {page: 0, size: 20},
      signal: controller.signal
    })
      .then(res => {
        if (controller.signal.aborted) return;
        const hold = (res.items || []).find(
          r =>
            r.status === 'Confirmed' &&
            (r.type === 'VEHICLE_IMMEDIATE' || r.type === 'VEHICLE_DIRECT_PICKUP') &&
            Boolean(r.expiresAt)
        );
        setActiveHold(hold && hold.expiresAt ? {...hold, expiresAt: hold.expiresAt} : null);
      })
      .catch(() => {
        // Ignore history lookup failures on public/catalog view
      });
    return () => controller.abort();
  }, [currentUser, reloadTrigger]);

  useEffect(() => {
    if (!activeHold?.expiresAt) return;
    setNowMs(Date.now());
    const timer = window.setInterval(() => setNowMs(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, [activeHold?.expiresAt]);

  useEffect(() => {
    const controller = new AbortController();
    api.request<HubOption[]>('/catalog/hubs', {signal: controller.signal})
      .then(res => setHubs(res || []))
      .catch(e => {
        if (e instanceof Error && e.name === 'AbortError') return;
      });
    return () => controller.abort();
  }, [reloadTrigger]);

  useEffect(() => {
    const controller = new AbortController();
    setBusy(true);
    setError('');

    const query: Record<string, string | number> = {page, size: 10};
    if (submittedKeyword) query.keyword = submittedKeyword;
    if (submittedHub) query.hubId = submittedHub;
    if (submittedType) query.vehicleType = submittedType;

    api.request<Page>('/catalog/search', {query, signal: controller.signal})
      .then(setData)
      .catch(e => {
        if (e instanceof Error && e.name === 'AbortError') return;
        setError(e instanceof Error ? e.message : 'Lỗi tải dữ liệu');
      })
      .finally(() => {
        if (!controller.signal.aborted) setBusy(false);
      });

    return () => controller.abort();
  }, [submittedKeyword, submittedHub, submittedType, page, reloadTrigger]);

  function handleSearch(e: FormEvent) {
    e.preventDefault();
    setPage(0);
    setSubmittedKeyword(keyword.trim());
    setSubmittedHub(selectedHub);
    setSubmittedType(selectedType);
  }

  function handleSelectType(val: string) {
    setSelectedType(val);
    setSubmittedType(val);
    setPage(0);
  }

  function handleSelectHub(val: string) {
    setSelectedHub(val);
    setSubmittedHub(val);
    setPage(0);
  }

  function handleRefresh() {
    setReloadTrigger(prev => prev + 1);
  }

  async function reserve(
    v: {id: number; code: string; hubId?: number | null; resourceVersion: number; allocationVersion: number},
    preferredHubId?: number | null
  ) {
    setReserving(v.id);
    setError('');
    setNotice('');
    const commandId = pending.current[v.id] || crypto.randomUUID();
    pending.current[v.id] = commandId;

    try {
      const result = await api.request<{
        id?: number;
        code: string;
        type?: string;
        status?: string;
        vehicleCode?: string | null;
        parkingSpaceCode?: string;
        expiresAt?: string;
      }>('/reservations/vehicle', {
        method: 'POST',
        body: {
          commandId,
          vehicleId: v.id,
          expectedResourceVersion: v.resourceVersion,
          expectedAllocationVersion: v.allocationVersion
        }
      });
      delete pending.current[v.id];
      if (result.expiresAt) {
        setActiveHold({
          id: result.id,
          code: result.code,
          type: result.type || 'VEHICLE_IMMEDIATE',
          status: result.status || 'Confirmed',
          vehicleCode: result.vehicleCode || v.code,
          expiresAt: result.expiresAt
        });
      }
      setData(old => old ? {
        ...old,
        items: old.items.filter(x => x.id !== v.id),
        totalElements: old.totalElements - 1
      } : old);

      const parkingCode = result.parkingSpaceCode;
      if (parkingCode) {
        setNotice(`Đã đặt giữ xe ${v.code} (Mã ${result.code}) và tự động giữ ô đỗ trả xe ${parkingCode} (UC06 → UC07) · Sẵn sàng nhận xe!`);
      } else {
        setNotice(`Đã đặt giữ xe ${v.code} (Mã ${result.code}) thành công.`);
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể đặt xe.');
    } finally {
      setReserving(null);
    }
  }

  async function pickup(v: {id: number; code: string; resourceVersion: number; allocationVersion: number}) {
    setReserving(v.id);
    setError('');
    setNotice('');
    const commandId = pending.current[v.id] || crypto.randomUUID();
    pending.current[v.id] = commandId;

    try {
      const result = await api.request<{code: string}>('/trips/pickup', {
        method: 'POST',
        body: {
          commandId,
          vehicleCode: v.code,
          expectedResourceVersion: v.resourceVersion,
          expectedAllocationVersion: v.allocationVersion
        }
      });
      delete pending.current[v.id];
      setActiveHold(null);
      setNotice(`Đã mở khóa xe ${v.code} · Chuyến ${result.code}`);
      setData(old => old ? {
        ...old,
        items: old.items.filter(x => x.id !== v.id),
        totalElements: old.totalElements - 1
      } : old);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể nhận xe.');
    } finally {
      setReserving(null);
    }
  }

  function renderBatteryStat(level: number | null) {
    const tone =
      level === null
        ? 'na'
        : level >= 70
          ? 'good'
          : level >= 30
            ? 'medium'
            : 'low';
    return (
      <div className={`m-battery-chip ${tone}`}>
        <IconBattery size={14} />
        <span>{level !== null ? `${level}%` : '--'}</span>
      </div>
    );
  }

  function formatVehicleType(t: string) {
    if (t === 'E_BIKE') return 'Xe đạp điện';
    if (t === 'E_SCOOTER') return 'Xe máy điện';
    return t;
  }

  const isEligibleUser = !!currentUser && ['Student', 'PrivateEVOwner'].includes(currentUser.role);
  const isOtherRole = currentUser && !isEligibleUser;

  return (
    <div className="m-stack">
      {/* Segmented Switcher + Refresh */}
      <div className="m-top-controls">
        <div className="m-segmented" role="tablist">
          <button
            type="button"
            role="tab"
            aria-selected={activeTab === 'journey'}
            className={`m-seg-btn ${activeTab === 'journey' ? 'active' : ''}`}
            onClick={() => setActiveTab('journey')}
          >
            <IconMapPin size={14} />
            <span>Bản đồ</span>
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={activeTab === 'catalog'}
            className={`m-seg-btn ${activeTab === 'catalog' ? 'active' : ''}`}
            onClick={() => setActiveTab('catalog')}
          >
            <IconOverview size={14} />
            <span>Danh sách</span>
          </button>
        </div>

        <button
          type="button"
          className="m-icon-round-btn"
          onClick={handleRefresh}
          title="Làm mới"
          aria-label="Làm mới"
        >
          <IconRefresh size={15} />
        </button>
      </div>

      {error && <div className="m-alert m-alert-error" role="alert">{error}</div>}
      {notice && <div className="m-alert m-alert-success" role="status">{notice}</div>}
      {activeHold?.expiresAt && (() => {
        const expiryMs = new Date(activeHold.expiresAt).getTime();
        const remainingSec = Number.isFinite(expiryMs)
          ? Math.max(0, Math.floor((expiryMs - nowMs) / 1000))
          : 0;
        return (
          <div
            className={`m-alert ${remainingSec > 0 ? 'm-alert-info' : 'm-alert-error'}`}
            aria-live="polite"
            style={{justifyContent: 'space-between', flexWrap: 'wrap'}}
          >
            <span style={{display: 'inline-flex', alignItems: 'center', gap: '8px', flexWrap: 'wrap'}}>
              <IconClock size={15} />
              <span>
                Đang giữ xe <strong>{activeHold.vehicleCode || ''}</strong> ({activeHold.code}):
              </span>
              <span className={`m-pill ${remainingSec > 60 ? 'm-pill-blue' : 'm-pill-red'}`}>
                {remainingSec > 0 ? `Còn ${formatMmSs(remainingSec)}` : 'Đã hết hạn giữ chỗ'}
              </span>
            </span>
            <Link
              to="/student/trips"
              style={{color: '#1d4ed8', fontWeight: 700, textDecoration: 'underline', fontSize: '12.5px'}}
            >
              Mở Chuyến đi để nhận xe →
            </Link>
          </div>
        );
      })()}

      {activeTab === 'journey' && (
        <JourneyMap
          currentUser={currentUser}
          onReserve={reserve}
          onPickup={pickup}
          reservingId={reserving}
        />
      )}

      {activeTab === 'catalog' && (
        <div className="m-stack">
          {/* Search + Pills */}
          <div className="m-card m-filter-box">
            <form onSubmit={handleSearch} className="m-search-row">
              <input
                type="text"
                aria-label="Tìm mã xe"
                value={keyword}
                onChange={e => setKeyword(e.target.value)}
                placeholder="Tìm mã xe, Hub..."
              />
              <button type="submit" className="m-btn-primary">Tìm</button>
            </form>

            <div className="m-filter-pills-row">
              <div className="m-pill-group">
                {TYPE_FILTERS.map(f => (
                  <button
                    key={f.value}
                    type="button"
                    className={`m-filter-pill ${selectedType === f.value ? 'active' : ''}`}
                    onClick={() => handleSelectType(f.value)}
                  >
                    {f.label}
                  </button>
                ))}
              </div>

              <select
                className="m-compact-select"
                value={selectedHub}
                onChange={e => handleSelectHub(e.target.value)}
                aria-label="Lọc theo Trạm Hub"
              >
                <option value="">Tất cả Hub</option>
                {hubs.map(h => (
                  <option key={h.id} value={h.id}>
                    {h.code} · {h.name}
                  </option>
                ))}
              </select>
            </div>
          </div>

          {busy && <div className="m-loading">Đang tải xe...</div>}

          {!busy && !error && data?.items.length === 0 && (
            <div className="m-empty-box">
              <span>Không có xe khả dụng</span>
              <button type="button" className="m-btn-ghost" onClick={handleRefresh}>
                <IconRefresh size={14} /> Thử lại
              </button>
            </div>
          )}

          {/* Vehicle Cards */}
          <div className="m-vehicle-list">
            {data?.items.map(v => {
              const isBike = v.vehicleType === 'E_BIKE';
              const pct = v.batteryLevel != null ? Math.max(0, Math.min(100, v.batteryLevel)) : 0;
              return (
                <div className="m-vehicle-card" key={v.id}>
                  <div className="m-vehicle-top">
                    <div className="m-vehicle-identity">
                      <div className={`m-vehicle-avatar ${isBike ? 'bike' : 'scooter'}`}>
                        {isBike ? <IconBike size={20} /> : <IconCar size={20} />}
                      </div>
                      <div>
                        <div className="m-vehicle-code-row">
                          <span className="m-vehicle-code">{v.code}</span>
                          <span className="m-pill m-pill-neutral">{formatVehicleType(v.vehicleType)}</span>
                        </div>
                        <div className="m-vehicle-hub">
                          <IconMapPin size={12} />
                          <span>{v.hubName || 'Chưa gắn Hub'}</span>
                        </div>
                      </div>
                    </div>

                    {renderBatteryStat(v.batteryLevel)}
                  </div>

                  {v.batteryLevel !== null && (
                    <div className="m-mini-progress">
                      <div
                        className={`m-mini-progress-fill ${pct >= 70 ? 'good' : pct >= 30 ? 'medium' : 'low'}`}
                        style={{width: `${pct}%`}}
                      />
                    </div>
                  )}

                  {isEligibleUser && (
                    <div className="m-vehicle-actions">
                      <button
                        type="button"
                        className="m-btn-outline"
                        disabled={reserving !== null}
                        onClick={() => reserve(v)}
                      >
                        {reserving === v.id ? '...' : 'Giữ chỗ'}
                      </button>
                      <button
                        type="button"
                        className="m-btn-primary"
                        disabled={reserving !== null}
                        onClick={() => pickup(v)}
                      >
                        {reserving === v.id ? '...' : 'Thuê xe'}
                      </button>
                    </div>
                  )}

                  {isOtherRole && (
                    <div className="m-role-hint">Chỉ xem khả dụng</div>
                  )}

                  {!currentUser && (
                    <div className="m-role-hint">Đăng nhập để thuê xe</div>
                  )}
                </div>
              );
            })}
          </div>

          {!error && data && data.totalElements > 0 && (
            <div className="m-pagination">
              <span>{data.page + 1} / {Math.max(1, data.totalPages)} · {data.totalElements} xe</span>
              <div className="m-pagination-btns">
                <button
                  type="button"
                  disabled={busy || page === 0}
                  onClick={() => setPage(page - 1)}
                >
                  Trước
                </button>
                <button
                  type="button"
                  disabled={busy || page + 1 >= data.totalPages}
                  onClick={() => setPage(page + 1)}
                >
                  Sau
                </button>
              </div>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
