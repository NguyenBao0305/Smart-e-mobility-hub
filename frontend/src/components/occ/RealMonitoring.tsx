import {useEffect, useState} from 'react';
import {ApiClient} from '../../api/client';
import {
  formatChargingPointStatus,
  formatMetricQuality,
  formatParkingStatus,
  formatReadinessLabel,
  formatVehicleStatus
} from '../../utils/statusLabels';
import {IconCharging, IconClock, IconHub, IconParking} from '../common/Icons';

const api = new ApiClient();

type Metric = {
  occupied: number;
  usable: number;
  percent: number | null;
  reason: string | null;
  quality: string;
};

type Hub = {
  id: number;
  code: string;
  name: string;
  status: string;
  parking: Metric;
  charging: Metric;
  observedAt: string | null;
};

type Overview = {
  snapshotAt: string;
  hubs: Hub[];
};

type Resources = {
  vehicles: {
    id: number;
    code: string;
    status: string;
    readiness: string;
    batteryLevel: number | null;
  }[];
  parkingSpaces: {
    id: number;
    code: string;
    status: string;
  }[];
  chargingPoints: {
    id: number;
    code: string;
    status: string;
    readiness: string;
  }[];
};

function ParkingMeter({m}: {m: Metric}) {
  if (m.percent === null && m.usable === 0) {
    return <span className="badge badge-neutral">N/A · {formatMetricQuality(m.reason || m.quality || 'NO_DATA')}</span>;
  }
  const pct = m.percent !== null ? Number(m.percent) : (m.usable > 0 ? (m.occupied / m.usable) * 100 : 0);
  const color = pct >= 85 ? '#ef4444' : pct >= 60 ? '#f59e0b' : '#10b981';
  const free = Math.max(0, m.usable - m.occupied);

  return (
    <div style={{minWidth: '150px', maxWidth: '190px'}}>
      <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '4px', fontSize: '12px'}}>
        <span style={{fontWeight: 700, color: '#1e293b'}}>
          {m.occupied}/{m.usable} ô <span style={{fontWeight: 500, color: '#64748b'}}>({pct.toFixed(1)}%)</span>
        </span>
        <span style={{fontSize: '11px', color, fontWeight: 700}}>
          {free} trống
        </span>
      </div>
      <div style={{width: '100%', height: '7px', background: '#e2e8f0', borderRadius: '9999px', overflow: 'hidden'}}>
        <div style={{width: `${Math.min(100, Math.max(0, pct))}%`, height: '100%', background: color, borderRadius: '9999px', transition: 'width 0.3s ease'}} />
      </div>
    </div>
  );
}

function ChargingMeter({m}: {m: Metric}) {
  if (m.percent === null && m.usable === 0) {
    return <span className="badge badge-neutral">N/A · {formatMetricQuality(m.reason || m.quality || 'NO_DATA')}</span>;
  }
  const pct = m.percent !== null ? Number(m.percent) : (m.usable > 0 ? (m.occupied / m.usable) * 100 : 0);
  const color = pct >= 85 ? '#ef4444' : pct >= 60 ? '#0284c7' : '#0ea5e9';
  const ready = Math.max(0, m.usable - m.occupied);

  return (
    <div style={{minWidth: '150px', maxWidth: '190px'}}>
      <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '4px', fontSize: '12px'}}>
        <span style={{fontWeight: 700, color: '#1e293b'}}>
          {m.occupied}/{m.usable} cổng <span style={{fontWeight: 500, color: '#64748b'}}>({pct.toFixed(1)}%)</span>
        </span>
        <span style={{fontSize: '11px', color: '#0284c7', fontWeight: 700}}>
          {ready} sẵn sàng
        </span>
      </div>
      <div style={{width: '100%', height: '7px', background: '#e2e8f0', borderRadius: '9999px', overflow: 'hidden'}}>
        <div style={{width: `${Math.min(100, Math.max(0, pct))}%`, height: '100%', background: color, borderRadius: '9999px', transition: 'width 0.3s ease'}} />
      </div>
    </div>
  );
}

export function RealMonitoring({details = false}: {details?: boolean}) {
  const [data, setData] = useState<Overview | null>(null);
  const [resources, setResources] = useState<Resources | null>(null);
  const [selected, setSelected] = useState('');
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    const c = new AbortController();
    api.request<Overview>('/occ/monitoring/overview', {signal: c.signal})
      .then(x => {
        setData(x);
        setSelected(String(x.hubs[0]?.id || ''));
      })
      .catch(e => {
        if (e.name !== 'AbortError') setError(e.message);
      })
      .finally(() => {
        if (!c.signal.aborted) setLoading(false);
      });
    return () => c.abort();
  }, []);

  useEffect(() => {
    if (!details || !selected) return;
    const c = new AbortController();
    setResources(null);
    api.request<Resources>(`/occ/monitoring/hubs/${selected}/resources`, {signal: c.signal})
      .then(setResources)
      .catch(e => {
        if (e.name !== 'AbortError') setError(e.message);
      });
    return () => c.abort();
  }, [selected, details]);

  return (
    <section className="card form">
      <h2>{details ? 'Chi tiết Tài nguyên theo Trạm Hub' : 'Giám sát Toàn cảnh Mạng lưới Hub'}</h2>
      <p className="student-subtitle">
        Ảnh chụp trạng thái cơ sở dữ liệu thời gian thực. Giám sát tỷ lệ lấp đầy ô đỗ, cổng sạc và tín hiệu kết nối IoT.
      </p>

      {loading && <p className="catalog-loading">Đang cập nhật số liệu giám sát...</p>}
      {error && <p className="catalog-error" role="alert">{error}</p>}

      {data && (
        <>
          <p style={{fontSize: '13px', color: '#64748b', display: 'flex', alignItems: 'center', gap: '6px', marginBottom: '14px'}}>
            <IconClock size={15} />
            Thời điểm chụp trạng thái: <strong>{new Date(data.snapshotAt).toLocaleString('vi-VN')}</strong>
          </p>

          <div className="scroll">
            <table>
              <thead>
                <tr>
                  <th>Trạm Hub</th>
                  <th>Ô đỗ chiếm dụng</th>
                  <th>Cổng sạc chiếm dụng</th>
                  <th>Viễn trắc gần nhất</th>
                </tr>
              </thead>
              <tbody>
                {data.hubs.map(h => (
                  <tr key={h.id}>
                    <td>
                      <div style={{fontWeight: 800, color: '#0f172a', fontSize: '13.5px'}}>{h.code}</div>
                      <div style={{fontSize: '12px', color: '#64748b'}}>{h.name}</div>
                    </td>
                    <td>
                      <ParkingMeter m={h.parking} />
                    </td>
                    <td>
                      <ChargingMeter m={h.charging} />
                    </td>
                    <td>
                      <span style={{fontSize: '12.5px', color: '#475569'}}>
                        {h.observedAt ? new Date(h.observedAt).toLocaleString('vi-VN') : 'Chưa có dữ liệu'}
                      </span>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          {details && (
            <div style={{marginTop: '28px'}}>
              <label style={{maxWidth: '360px'}}>
                Chọn Trạm Hub xem chi tiết tài nguyên:
                <select value={selected} onChange={e => setSelected(e.target.value)}>
                  {data.hubs.map(h => (
                    <option value={h.id} key={h.id}>
                      {h.code} · {h.name}
                    </option>
                  ))}
                </select>
              </label>

              {resources && (
                <div style={{marginTop: '20px', display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(280px, 1fr))', gap: '18px'}}>
                  {/* Danh sách Xe */}
                  <div style={{background: '#f8fafc', padding: '16px', borderRadius: '8px', border: '1px solid #e2e8f0'}}>
                    <h3 style={{marginTop: 0, display: 'flex', alignItems: 'center', gap: '6px', fontSize: '15px'}}>
                      <IconHub size={16} /> Phương tiện tại bãi ({resources.vehicles.length})
                    </h3>
                    {resources.vehicles.length === 0 ? (
                      <p style={{color: '#94a3b8', fontStyle: 'italic', fontSize: '13px'}}>Không có xe tại trạm này.</p>
                    ) : (
                      <div style={{display: 'flex', flexDirection: 'column', gap: '8px', marginTop: '10px'}}>
                        {resources.vehicles.map(v => (
                          <div key={v.id} style={{background: '#ffffff', padding: '10px 12px', borderRadius: '6px', border: '1px solid #cbd5e1', fontSize: '13px', display: 'flex', justifyContent: 'space-between', alignItems: 'center'}}>
                            <div>
                              <strong>{v.code}</strong>
                              <div style={{fontSize: '11.5px', color: '#64748b', marginTop: '2px'}}>
                                Sẵn sàng: {formatReadinessLabel(v.readiness)} · Pin: {v.batteryLevel === null ? 'N/A' : `${v.batteryLevel}%`}
                              </div>
                            </div>
                            <span
                              data-status={v.status}
                              className={`badge ${
                                v.status === 'Available'
                                  ? 'badge-success'
                                  : v.status === 'OutOfService'
                                    ? 'badge-danger'
                                    : ['WaitingForCharge', 'Charging'].includes(v.status)
                                      ? 'badge-warning'
                                      : 'badge-info'
                              }`}
                            >
                              {formatVehicleStatus(v.status)}
                            </span>
                          </div>
                        ))}
                      </div>
                    )}
                  </div>

                  {/* Danh sách Ô đỗ */}
                  <div style={{background: '#f8fafc', padding: '16px', borderRadius: '8px', border: '1px solid #e2e8f0'}}>
                    <h3 style={{marginTop: 0, display: 'flex', alignItems: 'center', gap: '6px', fontSize: '15px'}}>
                      <IconParking size={16} /> Ô đỗ ({resources.parkingSpaces.length})
                    </h3>
                    <div style={{display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(80px, 1fr))', gap: '8px', marginTop: '10px'}}>
                      {resources.parkingSpaces.map(p => (
                        <div key={p.id} style={{background: '#ffffff', padding: '8px', borderRadius: '6px', border: '1px solid #cbd5e1', textAlign: 'center', fontSize: '12.5px'}}>
                          <strong>{p.code}</strong>
                          <div
                            data-status={p.status}
                            style={{
                              fontSize: '10.5px',
                              color: p.status === 'Available' ? '#059669' : p.status === 'OutOfService' ? '#dc2626' : '#d97706',
                              fontWeight: 600,
                              marginTop: '2px'
                            }}
                          >
                            {formatParkingStatus(p.status)}
                          </div>
                        </div>
                      ))}
                    </div>
                  </div>

                  {/* Danh sách Cổng sạc */}
                  <div style={{background: '#f8fafc', padding: '16px', borderRadius: '8px', border: '1px solid #e2e8f0'}}>
                    <h3 style={{marginTop: 0, display: 'flex', alignItems: 'center', gap: '6px', fontSize: '15px'}}>
                      <IconCharging size={16} /> Cổng sạc ({resources.chargingPoints.length})
                    </h3>
                    <div style={{display: 'flex', flexDirection: 'column', gap: '8px', marginTop: '10px'}}>
                      {resources.chargingPoints.map(c => (
                        <div key={c.id} style={{background: '#ffffff', padding: '10px 12px', borderRadius: '6px', border: '1px solid #cbd5e1', fontSize: '13px', display: 'flex', justifyContent: 'space-between', alignItems: 'center'}}>
                          <div>
                            <strong>{c.code}</strong>
                            <div style={{fontSize: '11.5px', color: '#64748b', marginTop: '2px'}}>
                              Sẵn sàng: {formatReadinessLabel(c.readiness)}
                            </div>
                          </div>
                          <span
                            data-status={c.status}
                            className={`badge ${
                              c.status === 'Available'
                                ? 'badge-success'
                                : c.status === 'OutOfService'
                                  ? 'badge-danger'
                                  : 'badge-info'
                            }`}
                          >
                            {formatChargingPointStatus(c.status)}
                          </span>
                        </div>
                      ))}
                    </div>
                  </div>
                </div>
              )}
            </div>
          )}
        </>
      )}
    </section>
  );
}
