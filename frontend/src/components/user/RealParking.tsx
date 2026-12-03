import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { ApiClient } from '../../api/client';
import { IconAlertTriangle, IconCheckCircle, IconClock, IconParking, IconRefresh } from '../common/Icons';

const api = new ApiClient();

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

type UserInfo = {
  id: number;
  email: string;
  fullName: string;
  role: string;
};

type ReservationResult = {
  code: string;
  expiresAt: string;
  parkingSpaceId: number;
  spaceCode?: string;
};

export function RealParking() {
  const [hubs, setHubs] = useState<Hub[]>([]);
  const [hub, setHub] = useState('');
  const [spaces, setSpaces] = useState<Space[]>([]);
  const [currentUser, setCurrentUser] = useState<UserInfo | null>(null);
  const [hasActiveTrip, setHasActiveTrip] = useState<boolean | null>(null);

  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [activeRes, setActiveRes] = useState<ReservationResult | null>(null);
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    const c = new AbortController();
    api.request<UserInfo>('/users/me', { signal: c.signal })
      .then(setCurrentUser)
      .catch(() => { });

    api.request<{ items?: Array<{ status: string }> }>('/trips/history', { signal: c.signal })
      .then(res => {
        const hasActive = (res.items || []).some(t => t.status === 'Active');
        setHasActiveTrip(hasActive);
      })
      .catch(() => setHasActiveTrip(false));

    api.request<Hub[]>('/catalog/hubs', { signal: c.signal })
      .then(hList => {
        setHubs(hList || []);
        if (hList && hList.length > 0) {
          setHub(String(hList[0].id));
        }
      })
      .catch(e => {
        if (e.name !== 'AbortError') setError(e.message);
      });
    return () => c.abort();
  }, []);

  async function loadSpaces(hubId: string) {
    if (!hubId) {
      setSpaces([]);
      return;
    }
    setLoading(true);
    setError('');
    try {
      const p = await api.request<{ availableParkingSpaces: Space[] }>(`/catalog/hubs/${hubId}/availability`);
      setSpaces(p.availableParkingSpaces || []);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể tải ô đỗ.');
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    if (hub) {
      loadSpaces(hub);
    }
  }, [hub]);

  async function reserve(s: Space) {
    setBusy(true);
    setError('');
    setNotice('');
    try {
      const r = await api.request<{ code: string; expiresAt: string }>('/reservations/parking', {
        method: 'POST',
        body: {
          commandId: crypto.randomUUID(),
          parkingSpaceId: s.id,
          expectedResourceVersion: s.resourceVersion,
          expectedAllocationVersion: s.allocationVersion
        }
      });
      await loadSpaces(hub);
      setActiveRes({
        code: r.code,
        expiresAt: r.expiresAt,
        parkingSpaceId: s.id,
        spaceCode: s.code
      });
      setNotice(`Đã giữ ô ${s.code} · ${r.code}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể giữ chỗ.');
    } finally {
      setBusy(false);
    }
  }

  const isEligible = currentUser?.role === 'Student' || currentUser?.role === 'PrivateEVOwner';

  return (
    <div className="m-stack">
      {!isEligible && currentUser && (
        <div className="m-alert m-alert-info">
          <IconAlertTriangle size={15} />
          <span>Chỉ dành cho Sinh viên &amp; Chủ xe</span>
        </div>
      )}

      {hasActiveTrip === false && (
        <div
          className="m-alert m-alert-warning"
          role="alert"
          style={{
            background: '#fffbeb',
            borderColor: '#fde68a',
            color: '#92400e',
            alignItems: 'flex-start'
          }}
        >
          <IconAlertTriangle size={15} style={{ flexShrink: 0, marginTop: 2 }} />
          <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
            <span>Bạn cần nhận xe và bắt đầu chuyến đi trước khi đặt giữ ô đỗ trả xe tại Hub đích.</span>
            {currentUser?.role === 'PrivateEVOwner' && (
              <span style={{ fontSize: '12px', fontWeight: 500, color: '#78350f' }}>
                Lưu ý: Nếu bạn muốn đặt trước chỗ đỗ cho xe điện cá nhân, vui lòng sử dụng{' '}
                <Link
                  to="/student/private-ev"
                  className="m-inline-link"
                  style={{ color: '#b45309', textDecoration: 'underline' }}
                >
                  tab Xe riêng
                </Link>
                .
              </span>
            )}
          </div>
        </div>
      )}

      {error && <div className="m-alert m-alert-error" role="alert">{error}</div>}
      {notice && <div className="m-alert m-alert-success" role="status">{notice}</div>}

      {activeRes && (
        <div className="m-active-res-banner">
          <div className="m-active-res-top">
            <span className="m-pill m-pill-green"><IconCheckCircle size={12} /> Đang giữ chỗ</span>
            <Link to="/student/history" className="m-inline-link">Xem lịch sử →</Link>
          </div>
          <div className="m-active-res-main">
            <strong>{activeRes.spaceCode}</strong>
            <span>·</span>
            <span>{activeRes.code}</span>
          </div>
          <div className="m-active-res-exp">
            <IconClock size={12} /> Hạn: {new Date(activeRes.expiresAt).toLocaleTimeString('vi-VN')}
          </div>
        </div>
      )}

      {/* Hub Picker + Big Count */}
      <div className="m-card m-parking-bar">
        <select
          aria-label="Chọn Trạm Hub"
          value={hub}
          onChange={e => setHub(e.target.value)}
        >
          {hubs.map(h => (
            <option key={h.id} value={h.id}>
              {h.code} · {h.name}
            </option>
          ))}
        </select>

        <div className="m-parking-bar-right">
          <div className="m-parking-count-pill">
            <strong>{spaces.length}</strong>
            <span>trống</span>
          </div>
          <button
            type="button"
            className="m-icon-round-btn"
            onClick={() => loadSpaces(hub)}
            disabled={loading || !hub}
            title="Làm mới"
            aria-label="Làm mới"
          >
            <IconRefresh size={15} />
          </button>
        </div>
      </div>

      {hub && spaces.length === 0 && !loading && (
        <div className="m-empty-box">Hub này hết ô đỗ trống</div>
      )}

      <div className="m-slot-select-grid">
        {spaces.map(s => (
          <div key={s.id} className="m-slot-tile">
            <div className="m-slot-tile-head">
              <span className="m-slot-code"><IconParking size={15} /> {s.code}</span>
              <span className="m-status-dot green" />
            </div>
            <button
              type="button"
              className="m-btn-success m-btn-sm"
              disabled={busy || !isEligible || hasActiveTrip === false}
              onClick={() => reserve(s)}
              title={hasActiveTrip === false ? 'Cần có chuyến đi đang diễn ra để giữ chỗ' : undefined}
            >
              {busy ? '...' : (hasActiveTrip === false ? 'Cần nhận xe' : 'Giữ chỗ')}
            </button>
          </div>
        ))}
      </div>
    </div>
  );
}
