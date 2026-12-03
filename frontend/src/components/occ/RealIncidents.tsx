import {useEffect, useState, type FormEvent} from 'react';
import {ApiClient} from '../../api/client';
import {
  formatIncidentSeverity,
  formatIncidentStatus,
  formatMmSs,
  formatResourceStatus
} from '../../utils/statusLabels';
import {IconClock, IconIncident, IconSettings} from '../common/Icons';

const api = new ApiClient();
const SLA_WINDOW_MS = 180_000;

type Incident = {
  id: number;
  code: string;
  hubId: number;
  hubCode?: string;
  hubName?: string;
  vehicleId: number | null;
  vehicleCode?: string;
  vehicleModel?: string;
  chargingPointId: number | null;
  chargingPointCode?: string;
  diagnostic: {passed?: boolean} | null;
  deviceType: string;
  errorCode: string;
  severity: string;
  status: string;
  description: string;
  acknowledgedAt?: string | null;
  occurredAt?: string | null;
  resolvedAt?: string | null;
  slaAlertedAt?: string | null;
  version: number;
};

type Resource = {
  id: number;
  code: string;
  status: string;
  resourceVersion: number;
};

type Hub = {
  id: number;
  code: string;
  name: string;
  status?: string;
};

type Detail = {
  vehicles: Resource[];
  chargingPoints: Resource[];
};

type ActionModal = {
  incident: Incident;
  action: 'diagnose' | 'resolve' | 'escalate';
};

export function RealIncidents() {
  const [items, setItems] = useState<Incident[]>([]);
  const [hubs, setHubs] = useState<Hub[]>([]);
  const [hub, setHub] = useState('');
  const [detail, setDetail] = useState<Detail | null>(null);
  const [deviceType, setType] = useState('VEHICLE');
  const [resource, setResource] = useState('');
  const [code, setCode] = useState('ERR_BATTERY_OVERHEAT');
  const [severity, setSeverity] = useState('HIGH');
  const [description, setDescription] = useState('');
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(false);

  // Modal / Form state for Diagnostic, Resolve, Escalate
  const [actionModal, setActionModal] = useState<ActionModal | null>(null);
  const [actionReason, setActionReason] = useState('');
  const [actionTeam, setActionTeam] = useState('Đội Cơ điện & Bảo trì');
  const [actionEta, setActionEta] = useState(120);
  const [nowMs, setNowMs] = useState(() => Date.now());

  async function load() {
    const [h, i] = await Promise.all([
      api.request<{hubs: Hub[]}>('/occ/monitoring/overview'),
      api.request<{items: Incident[]}>('/occ/incidents', {query: {size: 100}})
    ]);
    setHubs(h.hubs.filter(x => x.status === 'ACTIVE'));
    setItems(i.items);
  }

  useEffect(() => {
    load().catch(e => setError(e.message));
  }, []);

  const hasUnacknowledged = items.some(
    i => i.status !== 'RESOLVED' && !i.acknowledgedAt && Boolean(i.occurredAt)
  );

  useEffect(() => {
    if (!hasUnacknowledged) return;
    setNowMs(Date.now());
    const timer = window.setInterval(() => setNowMs(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, [hasUnacknowledged]);

  useEffect(() => {
    if (!hub) {
      setDetail(null);
      return;
    }
    const c = new AbortController();
    api.request<Detail>(`/occ/monitoring/hubs/${hub}/resources`, {signal: c.signal})
      .then(d => {
        setDetail(d);
        setResource('');
      })
      .catch(e => {
        if (e.name !== 'AbortError') setError(e.message);
      });
    return () => c.abort();
  }, [hub]);

  const list = deviceType === 'VEHICLE' ? detail?.vehicles || [] : detail?.chargingPoints || [];

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!resource || !hub) return;
    setBusy(true);
    setError('');
    setNotice('');
    try {
      const target = list.find(x => String(x.id) === resource);
      if (!target) throw new Error('Không tìm thấy tài nguyên.');

      await api.request('/occ/incidents', {
        method: 'POST',
        body: {
          commandId: crypto.randomUUID(),
          deviceType,
          resourceId: target.id,
          errorCode: code,
          severity,
          description
        }
      });
      setDescription('');
      setResource('');
      await load();
      setNotice('Đã ghi nhận sự cố kỹ thuật và tự động cách ly tài nguyên sang trạng thái OutOfService.');
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể ghi nhận sự cố.');
    } finally {
      setBusy(false);
    }
  }

  async function acknowledgeIncident(i: Incident) {
    setBusy(true);
    setError('');
    setNotice('');
    try {
      await api.request(`/occ/incidents/${i.id}/acknowledge`, {
        method: 'POST',
        body: {
          commandId: crypto.randomUUID(),
          expectedVersion: i.version,
          reason: `Operator tiếp nhận xử lý sự cố ${i.code || `#${i.id}`}`
        }
      });
      await load();
      setNotice(`Đã tiếp nhận sự cố ${i.code || `#${i.id}`}.`);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể tiếp nhận sự cố.');
    } finally {
      setBusy(false);
    }
  }

  function getSlaBadge(i: Incident): {label: string; className: string; status: string} | null {
    if (i.status === 'RESOLVED') return null;
    if (i.acknowledgedAt) {
      return {label: 'Đã tiếp nhận', className: 'badge-info', status: 'ACKNOWLEDGED'};
    }
    if (i.occurredAt) {
      const occurredMs = new Date(i.occurredAt).getTime();
      if (Number.isFinite(occurredMs)) {
        const remainingSec = Math.floor((occurredMs + SLA_WINDOW_MS - nowMs) / 1000);
        if (remainingSec <= 0 || Boolean(i.slaAlertedAt)) {
          return {label: 'Quá hạn SLA 3p', className: 'badge-danger', status: 'SLA_BREACHED'};
        }
        return {
          label: `SLA ${formatMmSs(remainingSec)}`,
          className: remainingSec <= 60 ? 'badge-danger' : 'badge-warning',
          status: 'SLA_COUNTDOWN'
        };
      }
    }
    if (i.slaAlertedAt) {
      return {label: 'Quá hạn SLA 3p', className: 'badge-danger', status: 'SLA_BREACHED'};
    }
    return null;
  }

  async function submitAction(e: FormEvent) {
    e.preventDefault();
    if (!actionModal) return;
    const {incident: i, action} = actionModal;
    if (!actionReason.trim()) {
      setError('Vui lòng nhập ghi chú / lý do thao tác.');
      return;
    }

    setBusy(true);
    setError('');
    setNotice('');
    try {
      if (action === 'diagnose') {
        await api.request(`/occ/incidents/${i.id}/diagnose`, {
          method: 'POST',
          body: {
            commandId: crypto.randomUUID(),
            expectedVersion: i.version,
            reason: actionReason.trim()
          }
        });
        setNotice('Đã chạy chẩn đoán kiểm tra mô phỏng thành công.');
      } else if (action === 'resolve') {
        await api.request(`/occ/incidents/${i.id}/resolve`, {
          method: 'POST',
          body: {
            commandId: crypto.randomUUID(),
            expectedVersion: i.version,
            reason: actionReason.trim()
          }
        });
        setNotice('Đã khắc phục sự cố thành công và khôi phục tài nguyên nếu đủ điều kiện.');
      } else if (action === 'escalate') {
        if (!actionTeam.trim()) {
          setError('Vui lòng chỉ định đội bảo trì tiếp nhận.');
          setBusy(false);
          return;
        }
        const etaIso = new Date(Date.now() + (Number(actionEta) || 120) * 60_000).toISOString();
        await api.request(`/occ/incidents/${i.id}/escalate`, {
          method: 'POST',
          body: {
            commandId: crypto.randomUUID(),
            expectedVersion: i.version,
            reason: actionReason.trim(),
            team: actionTeam.trim(),
            eta: etaIso
          }
        });
        setNotice('Đã chuyển cấp sự cố sang đội bảo trì chuyên sâu thành công.');
      }
      setActionModal(null);
      setActionReason('');
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể thực hiện thao tác.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="card form">
      <h2>Xử lý Sự Cố Kỹ Thuật (Incident Management)</h2>
      <p className="student-subtitle">
        Quy trình xử lý sự cố thiết bị: Ghi nhận sự cố sẽ tự động chuyển tài nguyên sang trạng thái <strong>OutOfService</strong>, ngắt phiên sạc lỗi và cách ly khỏi danh mục khả dụng.
      </p>

      {error && <p className="catalog-error" role="alert">{error}</p>}
      {notice && <p className="catalog-notice" role="status">{notice}</p>}

      {/* Inline Action Form Modal */}
      {actionModal && (
        <form
          onSubmit={submitAction}
          style={{
            background: '#f8fafc',
            border: '2px solid #2563eb',
            borderRadius: '10px',
            padding: '20px',
            marginBottom: '24px'
          }}
        >
          <h4 style={{marginTop: 0, color: '#1e40af', fontSize: '15px', display: 'flex', alignItems: 'center', gap: '8px'}}>
            <IconSettings size={18} />
            Thao tác sự cố:{' '}
            {actionModal.action === 'diagnose'
              ? 'Chẩn đoán kỹ thuật'
              : actionModal.action === 'resolve'
              ? 'Khắc phục & Đóng sự cố'
              : 'Chuyển cấp bảo trì chuyên sâu'}{' '}
            {' '}— {actionModal.incident.code || `Sự cố #${actionModal.incident.id}`} (
            {actionModal.incident.deviceType === 'VEHICLE'
              ? (actionModal.incident.vehicleCode || `Xe #${actionModal.incident.vehicleId}`)
              : (actionModal.incident.chargingPointCode || `Cổng #${actionModal.incident.chargingPointId}`)}
            )
          </h4>

          <div style={{marginBottom: '14px'}}>
            <label>
              {actionModal.action === 'diagnose'
                ? 'Ghi chú kiểm tra chẩn đoán:'
                : actionModal.action === 'resolve'
                ? 'Biên bản nghiệm thu khắc phục:'
                : 'Lý do chuyển cấp bảo trì:'}
              <input
                type="text"
                required
                maxLength={500}
                placeholder="Nhập chi tiết biên bản / ghi chú..."
                value={actionReason}
                onChange={e => setActionReason(e.target.value)}
              />
            </label>
          </div>

          {actionModal.action === 'escalate' && (
            <div className="grid" style={{margin: '0 0 14px 0'}}>
              <label>
                Đội bảo trì tiếp nhận:
                <select value={actionTeam} onChange={e => setActionTeam(e.target.value)}>
                  <option value="Đội Cơ điện & Bảo trì">Đội Cơ điện & Bảo trì</option>
                  <option value="Đội Phần mềm & Viễn trắc IoT">Đội Phần mềm & Viễn trắc IoT</option>
                  <option value="Trung tâm Hỗ trợ Hãng xe">Trung tâm Hỗ trợ Hãng xe</option>
                </select>
              </label>

              <label>
                Thời gian dự kiến hoàn thành (ETA phút):
                <input
                  type="number"
                  min={10}
                  max={1440}
                  value={actionEta}
                  onChange={e => setActionEta(Number(e.target.value))}
                />
              </label>
            </div>
          )}

          <div style={{display: 'flex', gap: '10px'}}>
            <button disabled={busy}>Xác nhận thực hiện</button>
            <button
              type="button"
              className="secondary"
              disabled={busy}
              onClick={() => {
                setActionModal(null);
                setActionReason('');
              }}
            >
              Hủy bỏ
            </button>
          </div>
        </form>
      )}

      {items.length === 0 && <p style={{color: '#64748b', fontStyle: 'italic'}}>Chưa có sự cố nào được ghi nhận.</p>}

      <div style={{display: 'flex', flexDirection: 'column', gap: '12px'}}>
        {items.map(i => {
          const slaBadge = getSlaBadge(i);
          return (
          <div className="student-row" key={i.id} style={{padding: '16px 0'}}>
            <div>
              <div style={{display: 'flex', alignItems: 'center', gap: '10px', marginBottom: '6px', flexWrap: 'wrap'}}>
                <span className="badge badge-neutral" style={{fontSize: '12.5px', fontWeight: 700}}>
                  {i.code || `Sự cố #${i.id}`}
                </span>
                <strong style={{fontSize: '15px', color: '#1e293b'}}>
                  {i.deviceType === 'VEHICLE'
                    ? `Xe điện ${i.vehicleCode || '#' + i.vehicleId} ${i.vehicleModel ? `(${i.vehicleModel})` : ''} — ${i.hubName || i.hubCode || 'Hub #' + i.hubId}`
                    : `Cổng sạc ${i.chargingPointCode || '#' + i.chargingPointId} — ${i.hubName || i.hubCode || 'Hub #' + i.hubId}`}
                </strong>
                <span
                  data-status={i.severity}
                  className={`badge ${i.severity === 'CRITICAL' ? 'badge-danger' : (i.severity === 'HIGH' || i.severity === 'MEDIUM') ? 'badge-warning' : 'badge-neutral'}`}
                >
                  {formatIncidentSeverity(i.severity)}
                </span>
                <span
                  data-status={i.status}
                  className={`badge ${i.status === 'RESOLVED' ? 'badge-success' : i.status === 'ESCALATED' ? 'badge-danger' : 'badge-warning'}`}
                >
                  {formatIncidentStatus(i.status)}
                </span>
                {slaBadge && (
                  <span className={`badge ${slaBadge.className}`} data-status={slaBadge.status}>
                    <IconClock size={12} /> {slaBadge.label}
                  </span>
                )}
              </div>

              <p style={{fontSize: '13px', color: '#475569'}}>
                Mã lỗi: <code>{i.errorCode}</code> · Mô tả: {i.description}
                {i.diagnostic && (
                  <span style={{marginLeft: '10px'}}>
                    Chẩn đoán: {i.diagnostic.passed ? (
                      <span className="badge badge-success">Đạt yêu cầu</span>
                    ) : (
                      <span className="badge badge-danger">Không đạt</span>
                    )}
                  </span>
                )}
              </p>

              {i.status !== 'RESOLVED' && (
                <div style={{display: 'flex', gap: '8px', marginTop: '10px', flexWrap: 'wrap', alignItems: 'center'}}>
                  {!i.acknowledgedAt && (
                    <button
                      type="button"
                      disabled={busy}
                      onClick={() => acknowledgeIncident(i)}
                    >
                      Tiếp nhận
                    </button>
                  )}
                  {!i.diagnostic?.passed && (
                    <button
                      type="button"
                      className="secondary"
                      disabled={busy}
                      onClick={() => {
                        setActionModal({incident: i, action: 'diagnose'});
                        setActionReason('Chẩn đoán hệ thống cảm biến & tiếp xúc');
                      }}
                    >
                      Chẩn đoán kỹ thuật
                    </button>
                  )}
                  <button
                    type="button"
                    className="btn-success"
                    disabled={busy || !i.diagnostic?.passed}
                    title={!i.diagnostic?.passed ? 'Cần chẩn đoán đạt trước khi khắc phục' : undefined}
                    onClick={() => {
                      setActionModal({incident: i, action: 'resolve'});
                      setActionReason('Đã thay thế linh kiện và kiểm tra an toàn đạt chuẩn');
                    }}
                  >
                    Khắc phục & Khôi phục
                  </button>
                  {!i.diagnostic?.passed && (
                    <span style={{fontSize: '12px', color: '#64748b'}}>
                      Cần chẩn đoán đạt trước khi khắc phục
                    </span>
                  )}
                  {i.status !== 'ESCALATED' && (
                    <button
                      type="button"
                      className="secondary"
                      disabled={busy}
                      onClick={() => {
                        setActionModal({incident: i, action: 'escalate'});
                        setActionReason('Lỗi phần cứng vượt ngưỡng khắc phục tại chỗ');
                      }}
                    >
                      Chuyển cấp bảo trì
                    </button>
                  )}
                </div>
              )}
            </div>
          </div>
          );
        })}
      </div>

      <form onSubmit={submit} style={{marginTop: '32px'}}>
        <h3>Ghi nhận sự cố mới</h3>
        <div className="grid">
          <label>
            Hub xảy ra sự cố
            <select value={hub} onChange={e => setHub(e.target.value)} required>
              <option value="">-- Chọn Hub --</option>
              {hubs.map(h => (
                <option value={h.id} key={h.id}>
                  {h.code} · {h.name}
                </option>
              ))}
            </select>
          </label>

          <label>
            Loại tài nguyên
            <select
              value={deviceType}
              onChange={e => {
                setType(e.target.value);
                setResource('');
              }}
            >
              <option value="VEHICLE">Phương tiện (Xe)</option>
              <option value="CHARGING_POINT">Trụ / Cổng sạc</option>
            </select>
          </label>

          <label>
            Tài nguyên bị lỗi
            <select value={resource} onChange={e => setResource(e.target.value)} required>
              <option value="">-- Chọn tài nguyên --</option>
              {list.map(x => (
                <option value={x.id} key={x.id}>
                  {x.code} · Trạng thái: {formatResourceStatus(x.status)}
                </option>
              ))}
            </select>
          </label>

          <label>
            Mã lỗi kỹ thuật
            <select value={code} onChange={e => setCode(e.target.value)}>
              <option value="ERR_BATTERY_OVERHEAT">ERR_BATTERY_OVERHEAT — Quá nhiệt pin</option>
              <option value="ERR_CONNECTOR_LATCH">ERR_CONNECTOR_LATCH — Lỗi chốt khóa cổng sạc</option>
              <option value="ERR_COMM_TIMEOUT">ERR_COMM_TIMEOUT — Mất tín hiệu truyền thông IoT</option>
              <option value="ERR_BRAKE_PRESSURE">ERR_BRAKE_PRESSURE — Cảnh báo áp suất phanh</option>
              <option value="ERR_POWER_FLUCTUATION">ERR_POWER_FLUCTUATION — Dao động điện áp trụ sạc</option>
            </select>
          </label>

          <label>
            Mức độ nghiêm trọng
            <select value={severity} onChange={e => setSeverity(e.target.value)}>
              <option value="LOW">LOW — Thấp</option>
              <option value="MEDIUM">MEDIUM — Trung bình</option>
              <option value="HIGH">HIGH — Cao</option>
              <option value="CRITICAL">CRITICAL — Khẩn cấp</option>
            </select>
          </label>

          <label style={{gridColumn: '1 / -1'}}>
            Mô tả chi tiết sự cố
            <input
              required
              maxLength={1000}
              placeholder="Mô tả hiện tượng và ghi nhận tại bãi..."
              value={description}
              onChange={e => setDescription(e.target.value)}
            />
          </label>
        </div>
        <button disabled={busy || !resource}>
          <IconIncident size={16} /> Ghi nhận & Cách ly tài nguyên
        </button>
      </form>
    </section>
  );
}
