import {useEffect, useState} from 'react';
import {ApiClient} from '../../api/client';

const api = new ApiClient();

type Trip = {
  id: number;
  code: string;
  vehicleCode: string;
  ownerName: string;
  version: number;
  vehicleResourceVersion: number;
  startHub: string;
  startedAt: string;
};

type Hub = {
  id: number;
  code: string;
  name: string;
};

type Space = {
  id: number;
  code: string;
  status: string;
  resourceVersion: number;
  allocationVersion: number;
};

export function RealAssistedReturns() {
  const [trips, setTrips] = useState<Trip[]>([]);
  const [hubs, setHubs] = useState<Hub[]>([]);
  const [hub, setHub] = useState('');
  const [spaces, setSpaces] = useState<Space[]>([]);
  const [space, setSpace] = useState('');
  const [reasons, setReasons] = useState<Record<number, string>>({});
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(false);

  async function load() {
    setLoading(true);
    try {
      const [t, h] = await Promise.all([
        api.request<{items: Trip[]}>('/occ/trips/assistance'),
        api.request<{hubs: Hub[]}>('/occ/monitoring/overview')
      ]);
      setTrips(t.items || []);
      setHubs(h.hubs || []);
      if (!hub && h.hubs && h.hubs.length > 0) {
        setHub(String(h.hubs[0].id));
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể tải danh sách chuyến cần hỗ trợ.');
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    load().catch(e => setError(e.message));
  }, []);

  useEffect(() => {
    if (!hub) return;
    const c = new AbortController();
    api.request<{parkingSpaces: Space[]}>(`/occ/monitoring/hubs/${hub}/resources`, {signal: c.signal})
      .then(x => {
        const avail = (x.parkingSpaces || []).filter(s => s.status === 'Available');
        setSpaces(avail);
        if (avail.length > 0) {
          setSpace(String(avail[0].id));
        } else {
          setSpace('');
        }
      })
      .catch(e => {
        if (e.name !== 'AbortError') setError(e.message);
      });
    return () => c.abort();
  }, [hub, trips]);

  async function assist(t: Trip) {
    const p = spaces.find(s => String(s.id) === space);
    if (!p) {
      setError('Vui lòng chọn một ô đỗ còn trống tại Hub đích.');
      return;
    }
    const reasonText = (reasons[t.id] || '').trim();
    if (!reasonText) {
      setError('Vui lòng nhập lý do can thiệp bắt buộc theo quy tắc kiểm toán G-D10.');
      return;
    }

    setBusy(true);
    setError('');
    setNotice('');
    try {
      await api.request('/occ/trips/return', {
        method: 'POST',
        body: {
          reason: reasonText,
          request: {
            commandId: crypto.randomUUID(),
            tripId: t.id,
            destinationHubId: Number(hub),
            parkingSpaceId: p.id,
            expectedTripVersion: t.version,
            expectedResourceVersion: t.vehicleResourceVersion,
            expectedParkingVersion: p.resourceVersion,
            expectedParkingAllocationVersion: p.allocationVersion
          }
        }
      });
      await load();
      setNotice(`Đã hỗ trợ trả xe ${t.vehicleCode} (chuyến ${t.code}) về ô ${p.code} thành công.`);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể thực hiện trả xe hộ.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="card form" style={{marginTop: '24px'}}>
      <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '16px', flexWrap: 'wrap', gap: '10px'}}>
        <div>
          <h2 style={{margin: '0 0 6px 0', fontSize: '18px', color: '#1e293b'}}>
            Hỗ Trợ Trả Xe Cho Tài Khoản Bị Khóa
          </h2>
          <p style={{margin: 0, fontSize: '13px', color: '#64748b'}}>
            Theo quy tắc an toàn: Các chuyến đi đang hoạt động của tài khoản bị khóa không bị hủy tự động mà được điều phối viên vận hành hỗ trợ đưa xe về bãi và lưu vết nhật ký kiểm toán (Audit Log).
          </p>
        </div>
        <button
          type="button"
          className="secondary"
          onClick={load}
          disabled={loading}
        >
          {loading ? 'Đang tải...' : 'Làm mới'}
        </button>
      </div>

      {error && <p className="catalog-error" role="alert">{error}</p>}
      {notice && <p className="catalog-notice" role="status">{notice}</p>}

      {trips.length === 0 && !loading && (
        <div style={{background: '#f8fafc', border: '1px dashed #cbd5e1', borderRadius: '8px', padding: '20px', textAlign: 'center', color: '#64748b', fontSize: '14px'}}>
          Hiện không có chuyến đi nào của tài khoản Inactive cần hỗ trợ trả xe.
        </div>
      )}

      {trips.length > 0 && (
        <div style={{display: 'flex', flexDirection: 'column', gap: '16px'}}>
          <div style={{background: '#f8fafc', padding: '14px', borderRadius: '8px', border: '1px solid #e2e8f0', display: 'flex', gap: '16px', flexWrap: 'wrap', alignItems: 'center'}}>
            <label style={{fontSize: '13px', fontWeight: 600, color: '#334155'}}>
              Trạm Hub tiếp nhận:
              <select
                style={{display: 'block', marginTop: '4px', padding: '8px 12px', borderRadius: '6px', border: '1px solid #cbd5e1'}}
                value={hub}
                onChange={e => setHub(e.target.value)}
              >
                {hubs.map(h => (
                  <option key={h.id} value={h.id}>{h.code} · {h.name}</option>
                ))}
              </select>
            </label>

            <label style={{fontSize: '13px', fontWeight: 600, color: '#334155'}}>
              Ô đỗ trống tiếp nhận ({spaces.length}):
              <select
                style={{display: 'block', marginTop: '4px', padding: '8px 12px', borderRadius: '6px', border: '1px solid #cbd5e1'}}
                value={space}
                onChange={e => setSpace(e.target.value)}
              >
                {spaces.map(s => (
                  <option key={s.id} value={s.id}>{s.code}</option>
                ))}
              </select>
            </label>
          </div>

          {trips.map(t => (
            <div
              key={t.id}
              style={{
                border: '1px solid #fecaca',
                background: '#fff5f5',
                borderRadius: '10px',
                padding: '16px',
                display: 'flex',
                flexDirection: 'column',
                gap: '12px'
              }}
            >
              <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '8px'}}>
                <div>
                  <strong style={{fontSize: '16px', color: '#991b1b'}}>{t.code}</strong>
                  <span style={{marginLeft: '10px', background: '#fee2e2', color: '#991b1b', padding: '2px 8px', borderRadius: '6px', fontSize: '12px', fontWeight: 700}}>
                    Xe: {t.vehicleCode}
                  </span>
                  <span style={{marginLeft: '10px', background: '#f1f5f9', color: '#475569', padding: '2px 8px', borderRadius: '6px', fontSize: '12px'}}>
                    Chủ tài khoản: <strong>{t.ownerName}</strong> (Tài khoản Inactive)
                  </span>
                </div>
              </div>

              <div style={{display: 'flex', gap: '12px', alignItems: 'center', flexWrap: 'wrap'}}>
                <input
                  style={{flex: 1, minWidth: '280px', padding: '8px 12px', borderRadius: '6px', border: '1px solid #cbd5e1', fontSize: '13px'}}
                  placeholder="Nhập lý do kiểm toán (VD: Tài khoản bị khóa, Operator thu hồi xe)"
                  value={reasons[t.id] ?? 'Tài khoản Inactive theo quy định G-D10, hỗ trợ đưa xe về bãi.'}
                  onChange={e => setReasons({...reasons, [t.id]: e.target.value})}
                />
                <button
                  type="button"
                  disabled={busy || !space}
                  onClick={() => assist(t)}
                  style={{
                    padding: '8px 18px',
                    background: '#dc2626',
                    color: 'white',
                    border: 'none',
                    borderRadius: '6px',
                    fontWeight: 700,
                    fontSize: '13px',
                    cursor: 'pointer'
                  }}
                >
                  {busy ? 'Đang xử lý...' : 'Xác nhận trả xe hộ'}
                </button>
              </div>
            </div>
          ))}
        </div>
      )}
    </section>
  );
}
