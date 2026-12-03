import {useEffect, useState} from 'react';
import {Link} from 'react-router-dom';
import {ApiClient} from '../../api/client';
import {IconCharging, IconClock, IconParking} from '../common/Icons';

const api = new ApiClient();

type Hub = {
  id: number;
  code: string;
  name: string;
  location: string;
};

type Availability = {
  hub?: {
    id: number;
    code: string;
    name: string;
    location: string;
  };
  snapshotAt: string;
  availableParkingSpaces: {
    id: number;
    code: string;
  }[];
  availableChargingPoints: {
    id: number;
    code: string;
    observedAt: string | null;
  }[];
};

export function RealAvailability() {
  const [hubs, setHubs] = useState<Hub[]>([]);
  const [hub, setHub] = useState('');
  const [data, setData] = useState<Availability | null>(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    const c = new AbortController();
    api.request<Hub[]>('/catalog/hubs', {signal: c.signal})
      .then(list => {
        setHubs(list);
        if (list.length > 0 && !hub) {
          setHub(String(list[0].id));
        }
      })
      .catch(e => {
        if (e.name !== 'AbortError') setError(e.message);
      });
    return () => c.abort();
  }, []);

  useEffect(() => {
    if (!hub) {
      setData(null);
      return;
    }
    const c = new AbortController();
    setBusy(true);
    setError('');

    api.request<Availability>(`/catalog/hubs/${hub}/availability`, {signal: c.signal})
      .then(setData)
      .catch(e => {
        if (e.name !== 'AbortError') setError(e.message);
      })
      .finally(() => {
        if (!c.signal.aborted) setBusy(false);
      });

    return () => c.abort();
  }, [hub]);

  return (
    <div className="m-stack">
      {error && <div className="m-alert m-alert-error" role="alert">{error}</div>}

      {/* Hub Selector Pills */}
      <div className="m-hub-chip-scroll" role="tablist">
        {hubs.map(h => (
          <button
            key={h.id}
            type="button"
            role="tab"
            aria-selected={hub === String(h.id)}
            className={`m-hub-chip ${hub === String(h.id) ? 'active' : ''}`}
            onClick={() => setHub(String(h.id))}
          >
            <span className="m-hub-chip-code">{h.code}</span>
            <span className="m-hub-chip-name">{h.name}</span>
          </button>
        ))}
      </div>

      {busy && <div className="m-loading">Đang tải trạm...</div>}

      {data && !busy && (
        <div className="m-stack">
          {/* Two Big KPI Tiles */}
          <div className="m-kpi-pair">
            <div className="m-kpi-tile">
              <div className="m-kpi-top">
                <span className="m-kpi-icon blue"><IconParking size={18} /></span>
                <span className={`m-pill ${data.availableParkingSpaces.length > 0 ? 'm-pill-green' : 'm-pill-red'}`}>
                  {data.availableParkingSpaces.length > 0 ? 'Còn chỗ' : 'Đầy'}
                </span>
              </div>
              <div className="m-kpi-big">{data.availableParkingSpaces.length}</div>
              <div className="m-kpi-cap">Ô đỗ trống</div>
              <div className="m-mini-progress">
                <div
                  className={`m-mini-progress-fill ${data.availableParkingSpaces.length > 0 ? 'good' : 'low'}`}
                  style={{width: data.availableParkingSpaces.length > 0 ? `${Math.min(100, Math.max(20, data.availableParkingSpaces.length * 15))}%` : '0%'}}
                />
              </div>
            </div>

            <div className="m-kpi-tile">
              <div className="m-kpi-top">
                <span className="m-kpi-icon emerald"><IconCharging size={18} /></span>
                <span className={`m-pill ${data.availableChargingPoints.length > 0 ? 'm-pill-blue' : 'm-pill-red'}`}>
                  {data.availableChargingPoints.length > 0 ? 'Sẵn sàng' : 'Bận'}
                </span>
              </div>
              <div className="m-kpi-big">{data.availableChargingPoints.length}</div>
              <div className="m-kpi-cap">Cổng sạc trống</div>
              <div className="m-mini-progress">
                <div
                  className="m-mini-progress-fill blue"
                  style={{width: data.availableChargingPoints.length > 0 ? `${Math.min(100, Math.max(20, data.availableChargingPoints.length * 25))}%` : '0%'}}
                />
              </div>
            </div>
          </div>

          <div className="m-section-head-row">
            <div className="m-section-title">
              <IconParking size={14} />
              <span>Ô đỗ ({data.availableParkingSpaces.length})</span>
            </div>
            <Link to="/student/parking" className="m-inline-link">Giữ chỗ →</Link>
          </div>

          {data.availableParkingSpaces.length === 0 ? (
            <div className="m-empty-box">Hết ô đỗ trống</div>
          ) : (
            <div className="m-slot-pill-grid">
              {data.availableParkingSpaces.map(s => (
                <div className="m-slot-badge" key={s.id}>
                  <span className="m-status-dot green" />
                  <span>{s.code}</span>
                </div>
              ))}
            </div>
          )}

          <div className="m-section-head-row">
            <div className="m-section-title">
              <IconCharging size={14} />
              <span>Cổng sạc ({data.availableChargingPoints.length})</span>
            </div>
            <span className="m-time-stamp">
              <IconClock size={11} /> {new Date(data.snapshotAt).toLocaleTimeString('vi-VN')}
            </span>
          </div>

          {data.availableChargingPoints.length === 0 ? (
            <div className="m-empty-box">Không có cổng sạc trống</div>
          ) : (
            <div className="m-charger-grid">
              {data.availableChargingPoints.map(p => (
                <div className="m-charger-tile" key={p.id}>
                  <span className="m-charger-code">{p.code}</span>
                  <span className="m-pill m-pill-green">Sẵn sàng</span>
                </div>
              ))}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
