import {useEffect, useMemo, useRef, useState, type FormEvent} from 'react';
import {ApiClient, getAllPages} from '../../api/client';
import {
  formatChargingPointStatus,
  formatReadinessLabel,
  formatVehicleStatus
} from '../../utils/statusLabels';
import {
  IconAlertTriangle,
  IconBattery,
  IconCar,
  IconCharging,
  IconCheckCircle,
  IconMapPin,
  IconPlug,
  IconRadio,
  IconRefresh,
  IconResources,
} from '../common/Icons';
import './RealResources.css';

const api = new ApiClient();

type Vehicle = {
  id: number;
  code: string;
  licensePlate: string | null;
  typeId: number;
  typeName: string;
  hubId: number | null;
  hubCode: string | null;
  ownershipType: string;
  status: string;
  readiness: string;
  batteryLevel: number | null;
  resourceVersion: number;
  allocationVersion: number;
};

type Point = {
  id: number;
  code: string;
  hubId: number;
  hubCode: string;
  connectorType: string;
  maxPowerKw: number;
  status: string;
  readiness: string;
  resourceVersion: number;
  allocationVersion: number;
};

type VehicleType = {
  id: number;
  code: string;
  name: string;
  batteryCapacityKwh: number;
  supportedConnector: string;
  maxChargingPowerKw: number;
};

type Hub = {
  id: number;
  code: string;
  name: string;
  operationalStatus: string;
};

type TabKey = 'vehicles' | 'points' | 'types' | 'create';
type StatusFilter = 'ALL' | 'READY' | 'ACTIVE_FLOW' | 'DECOMMISSIONED';
type PanelMode = 'none' | 'edit' | 'decommission' | 'recommission';

type SelectedSelection =
  | {kind: 'vehicle'; id: number}
  | {kind: 'point'; id: number}
  | null;

type StatusVisual = {
  tone: 'available' | 'inuse' | 'charging' | 'waiting' | 'unverified' | 'decommissioned';
  label: string;
  subLabel: string;
};

function getVehicleVisual(v: Vehicle): StatusVisual {
  if (v.readiness === 'DECOMMISSIONED') {
    return {tone: 'decommissioned', label: 'Đã ngừng sử dụng', subLabel: 'DECOMMISSIONED'};
  }
  if (v.readiness !== 'VERIFIED') {
    return {tone: 'unverified', label: 'Chưa xác thực', subLabel: v.readiness};
  }
  switch (v.status) {
    case 'Available':
      return {tone: 'available', label: 'Sẵn sàng', subLabel: 'Available · VERIFIED'};
    case 'InUse':
    case 'Reserved':
      return {
        tone: 'inuse',
        label: v.status === 'Reserved' ? 'Đã đặt chỗ' : 'Đang đi',
        subLabel: v.status,
      };
    case 'Charging':
      return {tone: 'charging', label: 'Đang sạc', subLabel: 'Charging'};
    case 'WaitingForCharge':
      return {tone: 'waiting', label: 'Chờ sạc', subLabel: 'WaitingForCharge'};
    case 'OutOfService':
      return {tone: 'decommissioned', label: 'Ngừng phục vụ', subLabel: 'OutOfService'};
    default:
      return {tone: 'available', label: formatVehicleStatus(v.status), subLabel: v.readiness};
  }
}

function getPointVisual(p: Point): StatusVisual {
  if (p.readiness === 'DECOMMISSIONED') {
    return {tone: 'decommissioned', label: 'Đã ngừng sử dụng', subLabel: 'DECOMMISSIONED'};
  }
  if (p.readiness !== 'VERIFIED') {
    return {tone: 'unverified', label: 'Chưa xác thực', subLabel: p.readiness};
  }
  switch (p.status) {
    case 'Available':
      return {tone: 'available', label: 'Sẵn sàng', subLabel: 'Available · VERIFIED'};
    case 'Occupied':
      return {tone: 'charging', label: 'Đang sạc', subLabel: 'Occupied'};
    case 'Reserved':
      return {tone: 'inuse', label: 'Đã giữ chỗ', subLabel: 'Reserved'};
    case 'OutOfService':
      return {tone: 'decommissioned', label: 'Ngừng phục vụ', subLabel: 'OutOfService'};
    default:
      return {tone: 'available', label: formatChargingPointStatus(p.status), subLabel: p.readiness};
  }
}

function batteryColor(level: number | null): string {
  if (level === null) return '#94a3b8';
  if (level >= 60) return '#059669';
  if (level >= 25) return '#d97706';
  return '#dc2626';
}

export function RealResources() {
  const [vehicles, setVehicles] = useState<Vehicle[]>([]);
  const [points, setPoints] = useState<Point[]>([]);
  const [types, setTypes] = useState<VehicleType[]>([]);
  const [hubs, setHubs] = useState<Hub[]>([]);

  const [activeTab, setActiveTab] = useState<TabKey>('vehicles');
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState<StatusFilter>('ALL');
  const [selected, setSelected] = useState<SelectedSelection>(null);
  const [panelMode, setPanelMode] = useState<PanelMode>('none');

  // Inline action states
  const [editPlate, setEditPlate] = useState('');
  const [editVehicleTypeId, setEditVehicleTypeId] = useState<number>(0);
  const [editConnector, setEditConnector] = useState('STANDARD');
  const [editMaxPower, setEditMaxPower] = useState<number>(11);
  const [actionReason, setActionReason] = useState('');

  // Create form states
  const [kind, setKind] = useState<'vehicle' | 'point' | 'type'>('vehicle');
  const [code, setCode] = useState('');
  const [licensePlate, setLicensePlate] = useState('');
  const [name, setName] = useState('');
  const [hub, setHub] = useState('');
  const [type, setType] = useState('');
  const [capacity, setCapacity] = useState(10);
  const [createConnector, setCreateConnector] = useState('STANDARD');
  const [createPower, setCreatePower] = useState(11);

  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');

  const actionPanelRef = useRef<HTMLDivElement | null>(null);

  async function load() {
    const [v, p, t, h] = await Promise.all([
      getAllPages<Vehicle>(api, '/admin/vehicles'),
      getAllPages<Point>(api, '/admin/charging-points'),
      getAllPages<VehicleType>(api, '/admin/vehicle-types'),
      getAllPages<Hub>(api, '/admin/hubs'),
    ]);
    setVehicles(v.items);
    setPoints(p.items);
    setTypes(t.items);
    setHubs(h.items);
  }

  useEffect(() => {
    load()
      .catch(e => setError(e instanceof Error ? e.message : 'Không thể tải dữ liệu tài nguyên.'))
      .finally(() => setLoading(false));
  }, []);

  const selectedVehicle = useMemo(
    () => (selected?.kind === 'vehicle' ? vehicles.find(v => v.id === selected.id) ?? null : null),
    [selected, vehicles]
  );

  const selectedPoint = useMemo(
    () => (selected?.kind === 'point' ? points.find(p => p.id === selected.id) ?? null : null),
    [selected, points]
  );

  const filteredVehicles = useMemo(() => {
    const q = search.trim().toLowerCase();
    return vehicles.filter(v => {
      if (q) {
        const hay = `${v.code} ${v.typeName} ${v.hubCode || ''} ${v.licensePlate || ''}`.toLowerCase();
        if (!hay.includes(q)) return false;
      }
      if (statusFilter === 'DECOMMISSIONED') return v.readiness === 'DECOMMISSIONED';
      if (statusFilter === 'READY') return v.readiness === 'VERIFIED' && v.status === 'Available';
      if (statusFilter === 'ACTIVE_FLOW') {
        return v.readiness !== 'DECOMMISSIONED' && v.status !== 'Available';
      }
      return true;
    });
  }, [vehicles, search, statusFilter]);

  const filteredPoints = useMemo(() => {
    const q = search.trim().toLowerCase();
    return points.filter(p => {
      if (q) {
        const hay = `${p.code} ${p.hubCode} ${p.connectorType}`.toLowerCase();
        if (!hay.includes(q)) return false;
      }
      if (statusFilter === 'DECOMMISSIONED') return p.readiness === 'DECOMMISSIONED';
      if (statusFilter === 'READY') return p.readiness === 'VERIFIED' && p.status === 'Available';
      if (statusFilter === 'ACTIVE_FLOW') {
        return p.readiness !== 'DECOMMISSIONED' && p.status !== 'Available';
      }
      return true;
    });
  }, [points, search, statusFilter]);

  const stats = useMemo(() => {
    const readyVehicles = vehicles.filter(v => v.readiness === 'VERIFIED' && v.status === 'Available').length;
    const readyPoints = points.filter(p => p.readiness === 'VERIFIED' && p.status === 'Available').length;
    const busyVehicles = vehicles.filter(
      v => v.readiness !== 'DECOMMISSIONED' && ['InUse', 'Charging', 'WaitingForCharge', 'Reserved'].includes(v.status)
    ).length;
    const decommissionedCount =
      vehicles.filter(v => v.readiness === 'DECOMMISSIONED').length +
      points.filter(p => p.readiness === 'DECOMMISSIONED').length;
    return {readyVehicles, readyPoints, busyVehicles, decommissionedCount};
  }, [vehicles, points]);

  function selectTile(nextKind: 'vehicle' | 'point', id: number) {
    setError('');
    setPanelMode('none');
    setActionReason('');
    if (selected?.kind === nextKind && selected.id === id) {
      setSelected(null);
      return;
    }
    setSelected({kind: nextKind, id});
    setTimeout(() => {
      actionPanelRef.current?.scrollIntoView({behavior: 'smooth', block: 'nearest'});
    }, 60);
  }

  function switchTab(tab: TabKey) {
    setActiveTab(tab);
    setSelected(null);
    setPanelMode('none');
    setActionReason('');
  }

  function openEditMode() {
    setError('');
    if (selectedVehicle) {
      setEditPlate(selectedVehicle.licensePlate || '');
      setEditVehicleTypeId(selectedVehicle.typeId);
      setPanelMode('edit');
    } else if (selectedPoint) {
      setEditConnector(selectedPoint.connectorType || 'STANDARD');
      setEditMaxPower(Number(selectedPoint.maxPowerKw) || 11);
      setPanelMode('edit');
    }
  }

  function openDecommissionMode() {
    setError('');
    setActionReason('');
    setPanelMode('decommission');
  }

  function openRecommissionMode() {
    setError('');
    setActionReason('Admin khôi phục khai thác');
    setPanelMode('recommission');
  }

  async function submitEdit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    setNotice('');
    try {
      if (selectedVehicle) {
        await api.request(`/admin/vehicles/${selectedVehicle.id}`, {
          method: 'PUT',
          body: {
            licensePlate: editPlate.trim() || null,
            vehicleTypeId: editVehicleTypeId || selectedVehicle.typeId,
            expectedResourceVersion: selectedVehicle.resourceVersion,
            expectedAllocationVersion: selectedVehicle.allocationVersion,
          },
        });
        await load();
        setPanelMode('none');
        setNotice(`Đã cập nhật thông tin xe ${selectedVehicle.code}.`);
      } else if (selectedPoint) {
        await api.request(`/admin/charging-points/${selectedPoint.id}`, {
          method: 'PUT',
          body: {
            connectorType: editConnector,
            maxPowerKw: Number(editMaxPower),
            expectedResourceVersion: selectedPoint.resourceVersion,
            expectedAllocationVersion: selectedPoint.allocationVersion,
          },
        });
        await load();
        setPanelMode('none');
        setNotice(`Đã cập nhật cấu hình trụ sạc ${selectedPoint.code}.`);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể cập nhật tài nguyên.');
    } finally {
      setBusy(false);
    }
  }

  async function submitDecommission(e: FormEvent) {
    e.preventDefault();
    const target = selectedVehicle ?? selectedPoint;
    if (!target) return;
    const trimmed = actionReason.trim();
    if (!trimmed) {
      setError('Vui lòng nhập lý do ngừng sử dụng tài nguyên.');
      return;
    }
    const endpoint = selectedVehicle
      ? `/admin/vehicles/${target.id}/decommission`
      : `/admin/charging-points/${target.id}/decommission`;

    setBusy(true);
    setError('');
    setNotice('');
    try {
      await api.request(endpoint, {
        method: 'POST',
        body: {
          commandId: crypto.randomUUID(),
          expectedResourceVersion: target.resourceVersion,
          expectedAllocationVersion: target.allocationVersion,
          reason: trimmed,
        },
      });
      await load();
      setPanelMode('none');
      setActionReason('');
      setNotice(`Đã ngừng khai thác tài nguyên ${target.code}.`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể ngừng khai thác tài nguyên.');
    } finally {
      setBusy(false);
    }
  }

  async function submitRecommission(e: FormEvent) {
    e.preventDefault();
    const target = selectedVehicle ?? selectedPoint;
    if (!target) return;
    const endpoint = selectedVehicle
      ? `/admin/vehicles/${target.id}/recommission`
      : `/admin/charging-points/${target.id}/recommission`;

    setBusy(true);
    setError('');
    setNotice('');
    try {
      await api.request(endpoint, {
        method: 'POST',
        body: {
          commandId: crypto.randomUUID(),
          expectedResourceVersion: target.resourceVersion,
          expectedAllocationVersion: target.allocationVersion,
          reason: actionReason.trim() || 'Admin khôi phục khai thác',
        },
      });
      await load();
      setPanelMode('none');
      setActionReason('');
      setNotice(`Đã khôi phục khai thác tài nguyên ${target.code} (VERIFIED / Available).`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể khôi phục tài nguyên.');
    } finally {
      setBusy(false);
    }
  }

  async function verifyResource(resKind: 'VEHICLE' | 'CHARGING_POINT', resource: Vehicle | Point) {
    setBusy(true);
    setError('');
    setNotice('');
    try {
      await api.request('/demo/verify', {
        method: 'POST',
        body: {
          commandId: crypto.randomUUID(),
          resourceType: resKind,
          resourceId: resource.id,
          expectedResourceVersion: resource.resourceVersion,
          expectedAllocationVersion: resource.allocationVersion,
          batteryLevel: resKind === 'VEHICLE' ? 95 : null,
        },
      });
      await load();
      setNotice(`Đã nhận tín hiệu IoT! ${resource.code} đã được kích hoạt VERIFIED và sẵn sàng khai thác.`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể kích hoạt thiết bị IoT.');
    } finally {
      setBusy(false);
    }
  }

  async function saveNewResource(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    setNotice('');
    try {
      if (kind === 'vehicle') {
        await api.request('/admin/vehicles', {
          method: 'POST',
          body: {
            code,
            licensePlate: licensePlate.trim() || null,
            vehicleTypeId: Number(type),
            hubId: Number(hub),
            ownershipType: 'SHARED',
            ownerUserId: null,
          },
        });
      } else if (kind === 'point') {
        await api.request('/admin/charging-points', {
          method: 'POST',
          body: {
            code,
            hubId: Number(hub),
            connectorType: createConnector,
            maxPowerKw: Number(createPower),
          },
        });
      } else {
        await api.request('/admin/vehicle-types', {
          method: 'POST',
          body: {
            code,
            name,
            batteryCapacityKwh: capacity,
            supportedConnector: createConnector,
            maxChargingPowerKw: Number(createPower),
          },
        });
      }
      await load();
      setCode('');
      setLicensePlate('');
      setName('');
      setNotice('Đã thêm tài nguyên mới thành công.');
      if (kind === 'vehicle') setActiveTab('vehicles');
      else if (kind === 'point') setActiveTab('points');
      else setActiveTab('types');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Không thể lưu tài nguyên.');
    } finally {
      setBusy(false);
    }
  }

  const activeResource = selectedVehicle ?? selectedPoint;
  const activeVisual = selectedVehicle
    ? getVehicleVisual(selectedVehicle)
    : selectedPoint
      ? getPointVisual(selectedPoint)
      : null;

  return (
    <section className="card res-container">
      {/* Header */}
      <div className="res-header">
        <div className="res-header-title">
          <div className="res-header-icon">
            <IconResources size={22} />
          </div>
          <div>
            <h2>Quản trị Tài nguyên Mạng lưới</h2>
            <p className="res-header-sub">
              Nhấp vào từng ô thẻ phương tiện hoặc trụ sạc để xem chi tiết, sửa cấu hình, ngừng hoặc khôi phục khai thác.
            </p>
          </div>
        </div>
        <div className="res-header-actions">
          <button
            type="button"
            className="secondary"
            disabled={loading || busy}
            onClick={async () => {
              setLoading(true);
              setError('');
              try {
                await load();
                setNotice('Đã làm mới danh sách tài nguyên.');
              } catch (err) {
                setError(err instanceof Error ? err.message : 'Không thể làm mới dữ liệu.');
              } finally {
                setLoading(false);
              }
            }}
          >
            <IconRefresh size={16} /> Làm mới
          </button>
          <button type="button" onClick={() => switchTab('create')}>
            + Thêm tài nguyên
          </button>
        </div>
      </div>

      {/* KPI Strip */}
      <div className="res-summary-strip">
        <div className="res-kpi-pill">
          <div className="res-kpi-meta">
            <span className="res-kpi-label">Xe sẵn sàng</span>
            <span className="res-kpi-value">{stats.readyVehicles}</span>
            <span className="res-kpi-sub">Tổng {vehicles.length} xe dùng chung</span>
          </div>
          <div className="res-kpi-icon green">
            <IconCar size={18} />
          </div>
        </div>
        <div className="res-kpi-pill">
          <div className="res-kpi-meta">
            <span className="res-kpi-label">Trụ sạc sẵn sàng</span>
            <span className="res-kpi-value">{stats.readyPoints}</span>
            <span className="res-kpi-sub">Tổng {points.length} cổng sạc</span>
          </div>
          <div className="res-kpi-icon blue">
            <IconPlug size={18} />
          </div>
        </div>
        <div className="res-kpi-pill">
          <div className="res-kpi-meta">
            <span className="res-kpi-label">Xe đang vận hành / sạc</span>
            <span className="res-kpi-value">{stats.busyVehicles}</span>
            <span className="res-kpi-sub">Đang đi, sạc hoặc chờ sạc</span>
          </div>
          <div className="res-kpi-icon cyan">
            <IconCharging size={18} />
          </div>
        </div>
        <div className="res-kpi-pill">
          <div className="res-kpi-meta">
            <span className="res-kpi-label">Đã ngừng khai thác</span>
            <span className="res-kpi-value">{stats.decommissionedCount}</span>
            <span className="res-kpi-sub">Có thể khôi phục bất kỳ lúc nào</span>
          </div>
          <div className="res-kpi-icon slate">
            <IconRadio size={18} />
          </div>
        </div>
      </div>

      {error && <p role="alert">{error}</p>}
      {notice && <p role="status">{notice}</p>}

      {/* Tabs */}
      <div className="res-tabs" role="tablist">
        <button
          type="button"
          role="tab"
          aria-selected={activeTab === 'vehicles'}
          className={`res-tab-btn ${activeTab === 'vehicles' ? 'active' : ''}`}
          onClick={() => switchTab('vehicles')}
        >
          <IconCar size={16} />
          <span>Xe dùng chung</span>
          <span className="res-tab-count">{vehicles.length}</span>
        </button>

        <button
          type="button"
          role="tab"
          aria-selected={activeTab === 'points'}
          className={`res-tab-btn ${activeTab === 'points' ? 'active' : ''}`}
          onClick={() => switchTab('points')}
        >
          <IconCharging size={16} />
          <span>Cổng / Trụ sạc</span>
          <span className="res-tab-count">{points.length}</span>
        </button>

        <button
          type="button"
          role="tab"
          aria-selected={activeTab === 'types'}
          className={`res-tab-btn ${activeTab === 'types' ? 'active' : ''}`}
          onClick={() => switchTab('types')}
        >
          <IconBattery size={16} />
          <span>Loại xe</span>
          <span className="res-tab-count">{types.length}</span>
        </button>

        <button
          type="button"
          role="tab"
          aria-selected={activeTab === 'create'}
          className={`res-tab-btn ${activeTab === 'create' ? 'active' : ''}`}
          onClick={() => switchTab('create')}
        >
          <span>+ Thêm mới tài nguyên</span>
        </button>
      </div>

      {/* Filter Toolbar for Vehicles & Points */}
      {(activeTab === 'vehicles' || activeTab === 'points') && (
        <div className="res-toolbar">
          <div className="res-search-box">
            <input
              type="search"
              placeholder={
                activeTab === 'vehicles'
                  ? 'Tìm mã xe, biển số, dòng xe, Hub...'
                  : 'Tìm mã trụ sạc, chuẩn cắm, Hub...'
              }
              value={search}
              onChange={e => setSearch(e.target.value)}
            />
          </div>
          <div className="res-filter-pills">
            {(
              [
                ['ALL', 'Tất cả'],
                ['READY', 'Sẵn sàng'],
                ['ACTIVE_FLOW', 'Đang vận hành / Khác'],
                ['DECOMMISSIONED', 'Đã ngừng'],
              ] as const
            ).map(([key, label]) => (
              <button
                key={key}
                type="button"
                className={`res-filter-pill ${statusFilter === key ? 'active' : ''}`}
                onClick={() => setStatusFilter(key)}
              >
                {label}
              </button>
            ))}
          </div>
        </div>
      )}

      {loading && <p>Đang tải dữ liệu tài nguyên...</p>}

      {/* Tab: Vehicles Tile Grid */}
      {!loading && activeTab === 'vehicles' && (
        <>
          {filteredVehicles.length === 0 ? (
            <div className="res-empty-state">
              <p>Không có phương tiện nào khớp bộ lọc hiện tại.</p>
            </div>
          ) : (
            <div className="resource-tile-grid">
              {filteredVehicles.map(v => {
                const visual = getVehicleVisual(v);
                const isSelected = selected?.kind === 'vehicle' && selected.id === v.id;
                const isDecomm = v.readiness === 'DECOMMISSIONED';
                return (
                  <button
                    key={v.id}
                    type="button"
                    onClick={() => selectTile('vehicle', v.id)}
                    className={`resource-tile tone-${visual.tone} ${isSelected ? 'selected' : ''} ${
                      isDecomm ? 'is-decommissioned' : ''
                    }`}
                  >
                    <div className="resource-tile-top">
                      <div className="resource-tile-icon">
                        <IconCar size={26} />
                      </div>
                      <span className={`res-status-badge tone-${visual.tone}`}>
                        <span className="res-status-dot" />
                        {visual.label}
                      </span>
                    </div>

                    <div className="resource-tile-code-row">
                      <span className="resource-tile-code">{v.code}</span>
                      {v.licensePlate && <span className="resource-tile-plate">{v.licensePlate}</span>}
                    </div>

                    {v.batteryLevel !== null && (
                      <div className="res-battery-bar" title={`Pin ${v.batteryLevel}%`}>
                        <div
                          className="res-battery-fill"
                          style={{
                            width: `${Math.max(0, Math.min(100, v.batteryLevel))}%`,
                            background: batteryColor(v.batteryLevel),
                          }}
                        />
                      </div>
                    )}

                    <div className="resource-tile-specs">
                      <div className="resource-spec-row">
                        <span className="resource-spec-chip">
                          <IconBattery size={14} style={{color: batteryColor(v.batteryLevel)}} />
                          {v.batteryLevel === null ? 'N/A' : `${v.batteryLevel}%`}
                        </span>
                        <span style={{fontWeight: 600, color: '#334155'}}>{v.typeName}</span>
                      </div>
                      <div className="resource-spec-row">
                        <span className="resource-spec-hub">
                          <IconMapPin size={13} />
                          {v.hubCode || 'Ngoài khuôn viên'}
                        </span>
                        <span data-status={v.readiness} style={{fontSize: '11px', color: '#94a3b8'}}>{formatReadinessLabel(v.readiness)}</span>
                      </div>
                    </div>
                  </button>
                );
              })}
            </div>
          )}
        </>
      )}

      {/* Tab: Charging Points Tile Grid */}
      {!loading && activeTab === 'points' && (
        <>
          {filteredPoints.length === 0 ? (
            <div className="res-empty-state">
              <p>Không có trụ sạc nào khớp bộ lọc hiện tại.</p>
            </div>
          ) : (
            <div className="resource-tile-grid">
              {filteredPoints.map(p => {
                const visual = getPointVisual(p);
                const isSelected = selected?.kind === 'point' && selected.id === p.id;
                const isDecomm = p.readiness === 'DECOMMISSIONED';
                return (
                  <button
                    key={p.id}
                    type="button"
                    onClick={() => selectTile('point', p.id)}
                    className={`resource-tile tone-${visual.tone} ${isSelected ? 'selected' : ''} ${
                      isDecomm ? 'is-decommissioned' : ''
                    }`}
                  >
                    <div className="resource-tile-top">
                      <div className="resource-tile-icon">
                        <IconCharging size={26} />
                      </div>
                      <span className={`res-status-badge tone-${visual.tone}`}>
                        <span className="res-status-dot" />
                        {visual.label}
                      </span>
                    </div>

                    <div className="resource-tile-code-row">
                      <span className="resource-tile-code">{p.code}</span>
                      <span className="resource-tile-plate">{p.connectorType || 'STANDARD'}</span>
                    </div>

                    <div className="resource-tile-specs">
                      <div className="resource-spec-row">
                        <span className="resource-spec-chip">
                          <IconPlug size={14} style={{color: '#2563eb'}} />
                          {p.maxPowerKw ?? 11} kW
                        </span>
                        <span data-status={p.status} style={{fontWeight: 600, color: '#334155'}}>{formatChargingPointStatus(p.status)}</span>
                      </div>
                      <div className="resource-spec-row">
                        <span className="resource-spec-hub">
                          <IconMapPin size={13} />
                          {p.hubCode}
                        </span>
                        <span data-status={p.readiness} style={{fontSize: '11px', color: '#94a3b8'}}>{formatReadinessLabel(p.readiness)}</span>
                      </div>
                    </div>
                  </button>
                );
              })}
            </div>
          )}
        </>
      )}

      {/* Selected Resource Action Panel */}
      {(activeTab === 'vehicles' || activeTab === 'points') && activeResource && activeVisual && (
        <div ref={actionPanelRef} className="res-action-panel">
          <div className="res-action-head">
            <div className={`res-action-identity tone-${activeVisual.tone}`}>
              <div className="res-action-icon">
                {selectedVehicle ? <IconCar size={28} /> : <IconCharging size={28} />}
              </div>
              <div>
                <div className="res-action-title-row">
                  <h3 className="res-action-title">{activeResource.code}</h3>
                  <span className={`res-status-badge tone-${activeVisual.tone}`}>
                    <span className="res-status-dot" />
                    {activeVisual.label}
                  </span>
                  <span className="badge badge-neutral" data-status={activeResource.readiness}>{formatReadinessLabel(activeResource.readiness)}</span>
                </div>

                {selectedVehicle && (
                  <div className="res-action-sub">
                    <span>Dòng xe: <strong>{selectedVehicle.typeName}</strong></span>
                    <span>· Hub: <strong>{selectedVehicle.hubCode || 'Ngoài khuôn viên'}</strong></span>
                    <span>
                      · Pin:{' '}
                      <strong>
                        {selectedVehicle.batteryLevel === null ? 'N/A' : `${selectedVehicle.batteryLevel}%`}
                      </strong>
                    </span>
                    <span>· Biển số: <strong>{selectedVehicle.licensePlate || 'Chưa gắn'}</strong></span>
                  </div>
                )}

                {selectedPoint && (
                  <div className="res-action-sub">
                    <span>Hub: <strong>{selectedPoint.hubCode}</strong></span>
                    <span>· Công suất: <strong>{selectedPoint.maxPowerKw ?? 11} kW</strong></span>
                    <span>· Chuẩn cắm: <strong>{selectedPoint.connectorType || 'STANDARD'}</strong></span>
                    <span>· Trạng thái: <strong data-status={selectedPoint.status}>{formatChargingPointStatus(selectedPoint.status)}</strong></span>
                  </div>
                )}
              </div>
            </div>

            <div className="res-action-buttons">
              {activeResource.readiness === 'NOT_VERIFIED' && (
                <button
                  type="button"
                  className="res-btn-iot"
                  disabled={busy}
                  onClick={() =>
                    verifyResource(selectedVehicle ? 'VEHICLE' : 'CHARGING_POINT', activeResource)
                  }
                >
                  <IconRadio size={15} /> Kích hoạt IoT
                </button>
              )}

              {activeResource.readiness !== 'DECOMMISSIONED' && (
                <>
                  <button
                    type="button"
                    className="secondary"
                    disabled={busy}
                    onClick={openEditMode}
                  >
                    ✏️ {selectedVehicle ? 'Sửa đổi' : 'Sửa cấu hình'}
                  </button>

                  <button
                    type="button"
                    className="btn-danger"
                    disabled={busy}
                    onClick={openDecommissionMode}
                  >
                    <IconAlertTriangle size={15} /> Ngừng sử dụng
                  </button>
                </>
              )}

              {activeResource.readiness === 'DECOMMISSIONED' && (
                <button
                  type="button"
                  className="res-btn-restore"
                  disabled={busy}
                  onClick={openRecommissionMode}
                >
                  <IconRefresh size={15} /> Khôi phục sử dụng
                </button>
              )}

              <button
                type="button"
                className="secondary"
                disabled={busy}
                onClick={() => {
                  setSelected(null);
                  setPanelMode('none');
                }}
              >
                Đóng
              </button>
            </div>
          </div>

          {/* Inline Edit Sub-form */}
          {panelMode === 'edit' && selectedVehicle && (
            <form onSubmit={submitEdit} className="res-subform">
              <p className="res-subform-title">Chỉnh sửa thông tin phương tiện {selectedVehicle.code}</p>
              <div className="res-subform-grid">
                <label>
                  Biển số xe
                  <input
                    maxLength={30}
                    placeholder="VD: 59X3-123.45"
                    value={editPlate}
                    onChange={e => setEditPlate(e.target.value)}
                  />
                </label>
                <label>
                  Dòng xe
                  <select
                    value={editVehicleTypeId}
                    onChange={e => setEditVehicleTypeId(Number(e.target.value))}
                  >
                    {types.map(t => (
                      <option key={t.id} value={t.id}>
                        {t.code} · {t.name}
                      </option>
                    ))}
                  </select>
                </label>
              </div>
              <div className="res-subform-actions">
                <button type="button" className="secondary" onClick={() => setPanelMode('none')}>
                  Hủy
                </button>
                <button type="submit" disabled={busy}>
                  <IconCheckCircle size={15} /> Lưu thay đổi
                </button>
              </div>
            </form>
          )}

          {panelMode === 'edit' && selectedPoint && (
            <form onSubmit={submitEdit} className="res-subform">
              <p className="res-subform-title">Chỉnh sửa cấu hình trụ sạc {selectedPoint.code}</p>
              <div className="res-subform-grid">
                <label>
                  Chuẩn cổng sạc
                  <select value={editConnector} onChange={e => setEditConnector(e.target.value)}>
                    <option value="STANDARD">STANDARD</option>
                    <option value="TYPE2">TYPE2</option>
                  </select>
                </label>
                <label>
                  Công suất tối đa (kW)
                  <input
                    type="number"
                    min="0.01"
                    max="9999.99"
                    step="0.01"
                    required
                    value={editMaxPower}
                    onChange={e => setEditMaxPower(Number(e.target.value))}
                  />
                </label>
              </div>
              <div className="res-subform-actions">
                <button type="button" className="secondary" onClick={() => setPanelMode('none')}>
                  Hủy
                </button>
                <button type="submit" disabled={busy}>
                  <IconCheckCircle size={15} /> Lưu cấu hình
                </button>
              </div>
            </form>
          )}

          {/* Inline Decommission Sub-form */}
          {panelMode === 'decommission' && (
            <form onSubmit={submitDecommission} className="res-subform">
              <p className="res-subform-title">
                Xác nhận ngừng sử dụng tài nguyên {activeResource.code}
              </p>
              <label style={{margin: 0}}>
                Lý do ngừng khai thác
                <input
                  required
                  maxLength={500}
                  placeholder="VD: Bảo trì định kỳ, lỗi phần cứng hoặc tạm ngưng phục vụ..."
                  value={actionReason}
                  onChange={e => setActionReason(e.target.value)}
                />
              </label>
              <div className="res-subform-actions">
                <button type="button" className="secondary" onClick={() => setPanelMode('none')}>
                  Hủy
                </button>
                <button type="submit" className="btn-danger" disabled={busy}>
                  Xác nhận ngừng sử dụng
                </button>
              </div>
            </form>
          )}

          {/* Inline Recommission Sub-form */}
          {panelMode === 'recommission' && (
            <form onSubmit={submitRecommission} className="res-subform">
              <p className="res-subform-title">
                Khôi phục khai thác tài nguyên {activeResource.code}
              </p>
              <label style={{margin: 0}}>
                Lý do khôi phục
                <input
                  maxLength={500}
                  placeholder="Admin khôi phục khai thác"
                  value={actionReason}
                  onChange={e => setActionReason(e.target.value)}
                />
              </label>
              <div className="res-subform-actions">
                <button type="button" className="secondary" onClick={() => setPanelMode('none')}>
                  Hủy
                </button>
                <button type="submit" className="res-btn-restore" disabled={busy}>
                  Xác nhận khôi phục
                </button>
              </div>
            </form>
          )}
        </div>
      )}

      {/* Tab: Vehicle Types */}
      {!loading && activeTab === 'types' && (
        <div className="res-type-grid">
          {types.map(t => (
            <div key={t.id} className="res-type-card">
              <div className="res-type-head">
                <span className="res-type-code">{t.code}</span>
                <span className="badge badge-info">{t.supportedConnector}</span>
              </div>
              <div className="res-type-name">{t.name}</div>
              <div className="res-type-specs">
                <span><IconBattery size={14} /> Pin: <strong>{t.batteryCapacityKwh} kWh</strong></span>
                <span><IconCharging size={14} /> Sạc tối đa: <strong>{t.maxChargingPowerKw} kW</strong></span>
              </div>
            </div>
          ))}
        </div>
      )}

      {/* Tab: Create New Resource */}
      {activeTab === 'create' && (
        <form onSubmit={saveNewResource}>
          <h3>Thêm mới tài nguyên vào mạng lưới</h3>
          <p style={{marginBottom: '12px'}}>
            Phương tiện và trụ sạc mới khởi tạo ở trạng thái Chưa xác thực (
            <code>NOT_VERIFIED</code> / <code>OutOfService</code>) và sẵn sàng vận hành sau khi bấm{' '}
            <strong>Kích hoạt IoT</strong>.
          </p>
          <div className="grid">
            <label>
              Loại tài nguyên
              <select
                value={kind}
                onChange={e => setKind(e.target.value as 'vehicle' | 'point' | 'type')}
              >
                <option value="vehicle">Phương tiện dùng chung (Xe SHARED)</option>
                <option value="point">Cổng / Trụ sạc</option>
                <option value="type">Loại xe</option>
              </select>
            </label>

            <label>
              Mã định danh
              <input
                required
                maxLength={30}
                placeholder={kind === 'point' ? 'VD: CP-D05' : 'VD: CAR-TEST-01'}
                value={code}
                onChange={e => setCode(e.target.value)}
              />
            </label>

            {kind === 'vehicle' && (
              <label>
                Biển số (tuỳ chọn)
                <input
                  maxLength={30}
                  placeholder="VD: 59X3-888.99"
                  value={licensePlate}
                  onChange={e => setLicensePlate(e.target.value)}
                />
              </label>
            )}

            {kind === 'type' && (
              <label>
                Tên loại xe
                <input
                  required
                  placeholder="VD: VinFast VF 3"
                  value={name}
                  onChange={e => setName(e.target.value)}
                />
              </label>
            )}

            {kind !== 'type' && (
              <label>
                Trạm Hub trực thuộc
                <select required value={hub} onChange={e => setHub(e.target.value)}>
                  <option value="">Chọn Hub</option>
                  {hubs
                    .filter(h => h.operationalStatus === 'ACTIVE')
                    .map(h => (
                      <option value={h.id} key={h.id}>
                        {h.code} · {h.name}
                      </option>
                    ))}
                </select>
              </label>
            )}

            {kind === 'vehicle' && (
              <label>
                Dòng xe
                <select required value={type} onChange={e => setType(e.target.value)}>
                  <option value="">Chọn loại xe</option>
                  {types.map(t => (
                    <option value={t.id} key={t.id}>
                      {t.code} · {t.name}
                    </option>
                  ))}
                </select>
              </label>
            )}

            {kind !== 'vehicle' && (
              <>
                <label>
                  Chuẩn cổng sạc
                  <select value={createConnector} onChange={e => setCreateConnector(e.target.value)}>
                    <option value="STANDARD">STANDARD</option>
                    <option value="TYPE2">TYPE2</option>
                  </select>
                </label>
                <label>
                  Công suất sạc tối đa (kW)
                  <input
                    type="number"
                    min="0.01"
                    max="9999.99"
                    step="0.01"
                    value={createPower}
                    onChange={e => setCreatePower(Number(e.target.value))}
                    required
                  />
                </label>
              </>
            )}

            {kind === 'type' && (
              <label>
                Dung lượng pin (kWh)
                <input
                  type="number"
                  min="0.01"
                  max="9999.99"
                  step="0.01"
                  value={capacity}
                  onChange={e => setCapacity(Number(e.target.value))}
                  required
                />
              </label>
            )}
          </div>

          <div style={{display: 'flex', gap: '10px'}}>
            <button type="submit" disabled={busy}>
              <IconCheckCircle size={16} /> Thêm vào hệ thống
            </button>
            <button type="button" className="secondary" onClick={() => switchTab('vehicles')}>
              Quay lại lưới tài nguyên
            </button>
          </div>
        </form>
      )}
    </section>
  );
}
