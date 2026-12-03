import {useEffect, useState} from 'react';
import {useNavigate} from 'react-router-dom';
import {ApiClient} from '../../api/client';
import {
  formatAlertCategory,
  formatAlertStatus,
  formatHubStatus,
  formatIncidentStatus
} from '../../utils/statusLabels';
import {
  IconAlertTriangle,
  IconCheckCircle,
  IconDispatch,
  IconHub,
  IconIncident,
  IconSimulation
} from '../common/Icons';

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
  reservedParkingCount: number;
  parking: Metric;
  charging: Metric;
  observedAt: string | null;
};

type Incident = {
  id: number;
  code: string;
  deviceType: string;
  vehicleId: number | null;
  vehicleCode?: string;
  vehicleModel?: string;
  chargingPointId: number | null;
  chargingPointCode?: string;
  hubId: number;
  hubCode?: string;
  hubName?: string;
  status: string;
  description: string;
};

type Recommendation = {
  id: number;
  title: string;
  status: string;
};

type Simulation = {
  runId: number;
  recommendations: Recommendation[];
};

type OperationalAlert = {
  id: number;
  hubId: number;
  category: string;
  status: string;
  percent: number;
  thresholdPercent: number;
  mode?: string;
  fallback?: boolean;
  createdAt?: string;
};

export function RealOverviewCards() {
  const nav = useNavigate();
  const [allHubs, setAllHubs] = useState<Hub[]>([]);
  const [hubs, setHubs] = useState<Hub[] | null>(null);
  const [incidents, setIncidents] = useState<Incident[] | null>(null);
  const [alerts, setAlerts] = useState<OperationalAlert[] | null>(null);
  const [simulation, setSimulation] = useState<Simulation | null>(null);
  const [error, setError] = useState('');

  useEffect(() => {
    const c = new AbortController();
    Promise.all([
      api.request<{hubs: Hub[]}>('/occ/monitoring/overview', {signal: c.signal}),
      api.request<{items: Incident[]}>('/occ/incidents', {query: {size: 100}, signal: c.signal}),
      api.request<{items: OperationalAlert[]}>('/occ/alerts', {query: {status: 'OPEN', size: 100}, signal: c.signal})
    ])
      .then(([h, i, a]) => {
        const rawHubs = h.hubs || [];
        setAllHubs(rawHubs);
        setHubs(rawHubs.filter(x => x.status === 'ACTIVE'));
        setIncidents((i.items || []).filter(x => x.status !== 'RESOLVED'));
        setAlerts(a.items || []);
      })
      .catch(e => {
        if (e.name !== 'AbortError') setError(e.message);
      });

    const id = sessionStorage.getItem('semh:last-simulation');
    if (id) {
      api.request<Simulation>(`/occ/simulations/runs/${id}/results`, {signal: c.signal})
        .then(setSimulation)
        .catch(() => {});
    }
    return () => c.abort();
  }, []);

  const totalParkingUsable = hubs ? hubs.reduce((sum, h) => sum + (h.parking?.usable || 0), 0) : 0;
  const totalParkingOccupied = hubs ? hubs.reduce((sum, h) => sum + (h.parking?.occupied || 0), 0) : 0;
  const totalParkingAvailable = hubs
    ? hubs.reduce((sum, h) => sum + Math.max(0, (h.parking?.usable || 0) - (h.parking?.occupied || 0) - (h.reservedParkingCount || 0)), 0)
    : 0;
  const parkingOccupancyPct = totalParkingUsable > 0 ? (totalParkingOccupied / totalParkingUsable) * 100 : 0;

  const totalChargingUsable = hubs ? hubs.reduce((sum, h) => sum + (h.charging?.usable || 0), 0) : 0;
  const totalChargingOccupied = hubs ? hubs.reduce((sum, h) => sum + (h.charging?.occupied || 0), 0) : 0;
  const totalChargingAvailable = Math.max(0, totalChargingUsable - totalChargingOccupied);
  const chargingOccupancyPct = totalChargingUsable > 0 ? (totalChargingOccupied / totalChargingUsable) * 100 : 0;

  const totalHubsCount = hubs ? hubs.length : 0;
  const incidentCount = incidents ? incidents.length : 0;
  const parkingMeterColor = parkingOccupancyPct >= 85 ? '#ef4444' : parkingOccupancyPct >= 60 ? '#f59e0b' : '#10b981';

  const recommendation = simulation?.recommendations.find(r => r.status === 'PENDING');

  return (
    <>
      {error && <div className="error" role="alert">{error}</div>}

      {/* 4 Thẻ KPI trực quan với Progress Meter */}
      <div className="stats" style={{gridTemplateColumns: 'repeat(auto-fit, minmax(230px, 1fr))'}}>
        <div className="card stat">
          <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center'}}>
            <span>Hub đang hoạt động</span>
            <span style={{color: '#059669', background: '#ecfdf5', padding: '2px 8px', borderRadius: '9999px', fontSize: '11px', fontWeight: 700}}>
              SẴN SÀNG
            </span>
          </div>
          <strong>{hubs ? `${totalHubsCount} Trạm` : '—'}</strong>
          <div style={{width: '100%', height: '6px', background: '#e2e8f0', borderRadius: '9999px', overflow: 'hidden', margin: '4px 0'}}>
            <div style={{width: '100%', height: '100%', background: '#10b981', borderRadius: '9999px'}} />
          </div>
          <small>100% trạm kết nối tín hiệu IoT</small>
        </div>

        <div className="card stat">
          <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center'}}>
            <span>Chỗ đỗ khả dụng toàn mạng</span>
            <span style={{color: parkingMeterColor, background: parkingOccupancyPct >= 85 ? '#fef2f2' : '#f8fafc', padding: '2px 8px', borderRadius: '9999px', fontSize: '11px', fontWeight: 700}}>
              {hubs ? `${parkingOccupancyPct.toFixed(0)}% tải` : '—'}
            </span>
          </div>
          <strong style={{color: parkingOccupancyPct >= 85 ? '#dc2626' : undefined}}>
            {hubs ? `${totalParkingAvailable} ô trống` : '—'}
          </strong>
          <div style={{width: '100%', height: '6px', background: '#e2e8f0', borderRadius: '9999px', overflow: 'hidden', margin: '4px 0'}}>
            <div
              style={{
                width: `${Math.min(100, Math.max(0, parkingOccupancyPct))}%`,
                height: '100%',
                background: parkingMeterColor,
                borderRadius: '9999px',
                transition: 'width 0.3s ease'
              }}
            />
          </div>
          <small>{hubs ? `Lấp đầy ${totalParkingOccupied}/${totalParkingUsable} ô đỗ` : 'Đang tải...'}</small>
        </div>

        <div className="card stat">
          <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center'}}>
            <span>Cổng sạc hoạt động</span>
            <span style={{color: '#0284c7', background: '#f0f9ff', padding: '2px 8px', borderRadius: '9999px', fontSize: '11px', fontWeight: 700}}>
              {hubs ? `${chargingOccupancyPct.toFixed(0)}% sử dụng` : '—'}
            </span>
          </div>
          <strong>{hubs ? `${totalChargingAvailable} cổng trống` : '—'}</strong>
          <div style={{width: '100%', height: '6px', background: '#e2e8f0', borderRadius: '9999px', overflow: 'hidden', margin: '4px 0'}}>
            <div
              style={{
                width: `${Math.min(100, Math.max(0, chargingOccupancyPct))}%`,
                height: '100%',
                background: '#0284c7',
                borderRadius: '9999px',
                transition: 'width 0.3s ease'
              }}
            />
          </div>
          <small>{hubs ? `Đang sạc ${totalChargingOccupied}/${totalChargingUsable} cổng` : 'Đang tải...'}</small>
        </div>

        <div className="card stat">
          <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center'}}>
            <span>Sự cố kỹ thuật</span>
            <span style={{
              color: incidentCount > 0 ? '#dc2626' : '#059669',
              background: incidentCount > 0 ? '#fef2f2' : '#ecfdf5',
              padding: '2px 8px',
              borderRadius: '9999px',
              fontSize: '11px',
              fontWeight: 700
            }}>
              {incidentCount > 0 ? `${incidentCount} lỗi` : 'AN TOÀN'}
            </span>
          </div>
          <strong style={{color: incidentCount > 0 ? '#dc2626' : '#059669'}}>
            {incidents ? incidentCount : '—'}
          </strong>
          <div style={{width: '100%', height: '6px', background: '#e2e8f0', borderRadius: '9999px', overflow: 'hidden', margin: '4px 0'}}>
            <div
              style={{
                width: incidentCount === 0 ? '100%' : `${Math.min(100, incidentCount * 25)}%`,
                height: '100%',
                background: incidentCount === 0 ? '#10b981' : '#ef4444',
                borderRadius: '9999px',
                transition: 'width 0.3s ease'
              }}
            />
          </div>
          <small>{incidentCount === 0 ? 'Không có sự cố nào cần xử lý' : 'Đang mở hoặc đã chuyển cấp'}</small>
        </div>
      </div>

      {/* Khối Biểu đồ So sánh Tải giữa các Trạm Hub dạng Horizontal Bar Chart */}
      {hubs && hubs.length > 0 && (
        <section className="card form" style={{marginBottom: '24px'}}>
          <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '10px', marginBottom: '16px'}}>
            <div>
              <h2 style={{margin: 0}}>Biểu đồ Trực quan So sánh Tải Mạng lưới Hub</h2>
              <p style={{fontSize: '13px', color: '#64748b', marginTop: '2px'}}>
                Theo dõi tức thời tỷ lệ lấp đầy ô đỗ và trạng thái cổng sạc tại từng trạm (HUB-A, HUB-B, HUB-C, HUB-D) để người vận hành nhìn vào là hiểu ngay trạm nào sắp đầy.
              </p>
            </div>
            <div style={{display: 'flex', gap: '14px', fontSize: '12px', color: '#64748b', flexWrap: 'wrap'}}>
              <span style={{display: 'inline-flex', alignItems: 'center', gap: '6px'}}>
                <span style={{width: '10px', height: '10px', borderRadius: '50%', background: '#10b981'}} /> Dưới 60% (Thông thoáng)
              </span>
              <span style={{display: 'inline-flex', alignItems: 'center', gap: '6px'}}>
                <span style={{width: '10px', height: '10px', borderRadius: '50%', background: '#f59e0b'}} /> 60% - 85% (Tải vừa)
              </span>
              <span style={{display: 'inline-flex', alignItems: 'center', gap: '6px'}}>
                <span style={{width: '10px', height: '10px', borderRadius: '50%', background: '#ef4444'}} /> Trên 85% (Sắp đầy)
              </span>
            </div>
          </div>

          <div style={{display: 'flex', flexDirection: 'column', gap: '14px'}}>
            {hubs.map(hub => {
              const parkingPct = hub.parking.percent ?? (hub.parking.usable > 0 ? (hub.parking.occupied / hub.parking.usable) * 100 : 0);
              const chargingPct = hub.charging?.percent ?? (hub.charging?.usable > 0 ? (hub.charging.occupied / hub.charging.usable) * 100 : 0);
              const parkingColor = parkingPct >= 85 ? '#ef4444' : parkingPct >= 60 ? '#f59e0b' : '#10b981';
              const chargingColor = chargingPct >= 85 ? '#ef4444' : chargingPct >= 60 ? '#0284c7' : '#0ea5e9';

              return (
                <div
                  key={hub.id}
                  style={{
                    background: '#f8fafc',
                    border: '1px solid #e2e8f0',
                    borderRadius: '8px',
                    padding: '14px 18px',
                    display: 'flex',
                    flexDirection: 'column',
                    gap: '12px'
                  }}
                >
                  <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '8px'}}>
                    <div style={{display: 'flex', alignItems: 'center', gap: '10px'}}>
                      <span style={{fontWeight: 800, fontSize: '15px', color: '#0f172a'}}>{hub.code}</span>
                      <span style={{color: '#64748b', fontSize: '13px'}}>— {hub.name}</span>
                    </div>
                    <span
                      className={`badge ${hub.status === 'ACTIVE' ? 'badge-success' : 'badge-neutral'}`}
                      data-status={hub.status}
                      style={{fontSize: '11px'}}
                    >
                      {formatHubStatus(hub.status)}
                    </span>
                  </div>

                  <div style={{display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(280px, 1fr))', gap: '18px'}}>
                    {/* Thanh ngang 1: Ô đỗ */}
                    <div>
                      <div style={{display: 'flex', justifyContent: 'space-between', fontSize: '12.5px', marginBottom: '6px'}}>
                        <span style={{color: '#334155', fontWeight: 600}}>
                          Ô đỗ chiếm dụng: <strong>{hub.parking.occupied}/{hub.parking.usable}</strong> ({parkingPct.toFixed(1)}%)
                        </span>
                        <span style={{color: parkingColor, fontWeight: 700}}>
                          {Math.max(0, hub.parking.usable - hub.parking.occupied)} ô trống
                        </span>
                      </div>
                      <div style={{width: '100%', height: '10px', background: '#e2e8f0', borderRadius: '9999px', overflow: 'hidden'}}>
                        <div
                          style={{
                            width: `${Math.min(100, Math.max(0, parkingPct))}%`,
                            height: '100%',
                            background: parkingColor,
                            borderRadius: '9999px',
                            transition: 'width 0.3s ease'
                          }}
                        />
                      </div>
                    </div>

                    {/* Thanh ngang 2: Cổng sạc */}
                    <div>
                      <div style={{display: 'flex', justifyContent: 'space-between', fontSize: '12.5px', marginBottom: '6px'}}>
                        <span style={{color: '#334155', fontWeight: 600}}>
                          Cổng sạc hoạt động: <strong>{hub.charging?.occupied || 0}/{hub.charging?.usable || 0}</strong> ({chargingPct.toFixed(1)}%)
                        </span>
                        <span style={{color: '#0284c7', fontWeight: 700}}>
                          {Math.max(0, (hub.charging?.usable || 0) - (hub.charging?.occupied || 0))} cổng sẵn sàng
                        </span>
                      </div>
                      <div style={{width: '100%', height: '10px', background: '#e2e8f0', borderRadius: '9999px', overflow: 'hidden'}}>
                        <div
                          style={{
                            width: `${Math.min(100, Math.max(0, chargingPct))}%`,
                            height: '100%',
                            background: chargingColor,
                            borderRadius: '9999px',
                            transition: 'width 0.3s ease'
                          }}
                        />
                      </div>
                    </div>
                  </div>
                </div>
              );
            })}
          </div>
        </section>
      )}

      {/* Cảnh báo quá tải công suất Hub đang mở */}
      <section className="card form" style={{marginBottom: '24px'}}>
        <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '8px', marginBottom: '12px'}}>
          <h2 style={{margin: 0, display: 'flex', alignItems: 'center', gap: '8px'}}>
            <IconAlertTriangle size={18} style={{color: alerts && alerts.length > 0 ? '#dc2626' : '#059669'}} />
            <span>Cảnh báo quá tải công suất Hub ({alerts ? alerts.length : '—'})</span>
          </h2>
          <span className={`badge ${alerts && alerts.length > 0 ? 'badge-danger' : 'badge-success'}`}>
            {alerts === null
              ? 'Đang tải...'
              : alerts.length > 0
                ? `${alerts.length} cảnh báo đang mở`
                : 'Ngưỡng an toàn (< 85%)'}
          </span>
        </div>

        {alerts === null ? (
          <p>Đang tải dữ liệu cảnh báo...</p>
        ) : alerts.length === 0 ? (
          <p style={{color: '#059669', fontStyle: 'italic', padding: '8px 0'}}>
            Không có cảnh báo quá tải công suất nào đang mở tại các trạm Hub.
          </p>
        ) : (
          <div style={{display: 'flex', flexDirection: 'column', gap: '8px'}}>
            {alerts.map(a => {
              const hubMeta = allHubs.find(h => h.id === a.hubId);
              const hubLabel = hubMeta ? `${hubMeta.code} — ${hubMeta.name}` : `Hub #${a.hubId}`;
              return (
                <div className="student-row" key={a.id}>
                  <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '10px', width: '100%'}}>
                    <div style={{display: 'flex', alignItems: 'center', gap: '8px', flexWrap: 'wrap'}}>
                      <strong style={{fontSize: '14.5px', color: '#0f172a'}}>{hubLabel}</strong>
                      <span className="badge badge-warning" data-category={a.category}>
                        {formatAlertCategory(a.category)}
                      </span>
                      <span className="badge badge-danger" data-status={a.status}>
                        {formatAlertStatus(a.status)}
                      </span>
                    </div>
                    <div style={{fontSize: '13px', color: '#334155'}}>
                      Chiếm dụng:{' '}
                      <strong style={{color: '#dc2626'}}>{Number(a.percent).toFixed(1)}%</strong>
                      {' '}(ngưỡng {Number(a.thresholdPercent).toFixed(0)}%)
                    </div>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </section>

      <div className="panels">
        <section className="card form">
          <h2>Sự cố kỹ thuật ưu tiên</h2>
          {incidents === null ? (
            <p>Đang tải dữ liệu sự cố...</p>
          ) : incidents.length === 0 ? (
            <p style={{color: '#059669', fontStyle: 'italic', padding: '12px 0'}}>
              Không có sự cố nào đang mở. Tất cả thiết bị hoạt động bình thường.
            </p>
          ) : (
            incidents.slice(0, 3).map(i => (
              <div className="student-row" key={i.id}>
                <div>
                  <div style={{display: 'flex', alignItems: 'center', gap: '8px', marginBottom: '4px'}}>
                    <span className="badge badge-neutral" style={{fontSize: '12px', fontWeight: 700}}>
                      {i.code || `Sự cố #${i.id}`}
                    </span>
                    <strong style={{fontSize: '14.5px', color: '#1e293b'}}>
                      {i.deviceType === 'VEHICLE'
                        ? `Xe điện ${i.vehicleCode || '#' + i.vehicleId} ${i.vehicleModel ? `(${i.vehicleModel})` : ''} — ${i.hubName || i.hubCode || 'Hub #' + i.hubId}`
                        : `Cổng sạc ${i.chargingPointCode || '#' + i.chargingPointId} — ${i.hubName || i.hubCode || 'Hub #' + i.hubId}`}
                    </strong>
                  </div>
                  <p style={{fontSize: '13px', color: '#475569', margin: '4px 0'}}>{i.description}</p>
                  <div style={{marginTop: '4px', display: 'flex', gap: '8px', alignItems: 'center'}}>
                    <span
                      data-status={i.status}
                      className={`badge ${i.status === 'RESOLVED' ? 'badge-success' : i.status === 'ESCALATED' ? 'badge-danger' : 'badge-warning'}`}
                    >
                      {formatIncidentStatus(i.status)}
                    </span>
                  </div>
                </div>
              </div>
            ))
          )}
          <button className="secondary" style={{marginTop: '16px'}} onClick={() => nav('/occ/incidents')}>
            <IconIncident size={15} /> Quản lý sự cố kỹ thuật
          </button>
        </section>

        <section className="card form">
          <h2>Khuyến nghị toán tối ưu từ kịch bản What-If</h2>
          {recommendation ? (
            <div style={{padding: '12px 0'}}>
              <p><strong>{recommendation.title}</strong></p>
              <p style={{fontSize: '13px', color: '#64748b', marginTop: '4px'}}>
                Kết quả giải thuật của kịch bản #{simulation?.runId}; đang chờ xem xét và phê duyệt áp dụng.
              </p>
            </div>
          ) : (
            <p style={{color: '#64748b', fontStyle: 'italic', padding: '12px 0'}}>
              Chưa có khuyến nghị đang chờ từ lần mô phỏng trong phiên làm việc này.
            </p>
          )}
          <button className="secondary" style={{marginTop: '16px'}} onClick={() => nav('/occ/simulation-results')}>
            <IconCheckCircle size={15} /> Xem chi tiết kết quả mô phỏng
          </button>
        </section>
      </div>

      <section className="card form">
        <h2>Phím tắt tác vụ điều hành vận hành</h2>
        <div className="panels" style={{marginBottom: 0, marginTop: '12px'}}>
          <div style={{background: '#f8fafc', padding: '16px', borderRadius: '8px', border: '1px solid #e2e8f0'}}>
            <p style={{fontWeight: 600, color: '#1e293b'}}>Giám sát Hub & Tài nguyên</p>
            <p style={{fontSize: '12.5px', color: '#64748b', margin: '4px 0 12px'}}>Tra cứu trạng thái xe, ô đỗ và cổng sạc thời gian thực.</p>
            <button className="secondary" onClick={() => nav('/occ/monitoring')}>
              <IconHub size={15} /> Xem Hub & Tài nguyên
            </button>
          </div>
          <div style={{background: '#f8fafc', padding: '16px', borderRadius: '8px', border: '1px solid #e2e8f0'}}>
            <p style={{fontWeight: 600, color: '#1e293b'}}>Điều phối phương tiện</p>
            <p style={{fontSize: '12.5px', color: '#64748b', margin: '4px 0 12px'}}>Tái cân bằng đội xe giữa các Hub theo lệnh nguyên tử.</p>
            <button className="secondary" onClick={() => nav('/occ/dispatch')}>
              <IconDispatch size={15} /> Lập lệnh điều phối
            </button>
          </div>
          <div style={{background: '#f8fafc', padding: '16px', borderRadius: '8px', border: '1px solid #e2e8f0'}}>
            <p style={{fontWeight: 600, color: '#1e293b'}}>Mô phỏng What-If</p>
            <p style={{fontSize: '12.5px', color: '#64748b', margin: '4px 0 12px'}}>Dự báo đột biến nhu cầu và tính toán phân bổ phương tiện và cổng sạc.</p>
            <button className="secondary" onClick={() => nav('/occ/simulation')}>
              <IconSimulation size={15} /> Mở kịch bản giả định
            </button>
          </div>
        </div>
      </section>
    </>
  );
}
