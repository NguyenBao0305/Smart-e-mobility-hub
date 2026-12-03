import {useEffect, useRef, useState} from 'react';
import {ApiClient} from '../../api/client';
import {IconCar, IconClock, IconMapPin, IconParking, IconRefresh} from '../common/Icons';

const api = new ApiClient();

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

type Page = {
  items: Reservation[];
  totalElements: number;
};

export function RealReservations() {
  const [data, setData] = useState<Page | null>(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState<number | null>(null);
  const [notice, setNotice] = useState('');
  const keys = useRef<Record<number, string>>({});

  async function load(signal?: AbortSignal) {
    return api.request<Page>('/reservations/history', {signal});
  }

  useEffect(() => {
    const c = new AbortController();
    load(c.signal)
      .then(setData)
      .catch(e => {
        if (e.name !== 'AbortError') setError(e.message);
      });
    return () => c.abort();
  }, []);

  async function cancel(r: Reservation) {
    if (!window.confirm(`Hủy đặt chỗ ${r.code}?`)) return;
    setBusy(r.id);
    setError('');
    setNotice('');
    const commandId = keys.current[r.id] || crypto.randomUUID();
    keys.current[r.id] = commandId;

    try {
      await api.request(`/reservations/${r.id}/cancel`, {
        method: 'POST',
        body: {commandId, expectedVersion: r.version}
      });
      delete keys.current[r.id];
      setData(await load());
      setNotice(`Đã hủy ${r.code}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể hủy đặt chỗ.');
    } finally {
      setBusy(null);
    }
  }

  async function checkIn(r: Reservation) {
    setBusy(r.id);
    setError('');
    setNotice('');
    try {
      await api.request(`/reservations/${r.id}/check-in`, {
        method: 'POST',
        body: {commandId: crypto.randomUUID(), expectedVersion: r.version}
      });
      setData(await load());
      setNotice(`Đã nhận chỗ ${r.code}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể nhận chỗ.');
    } finally {
      setBusy(null);
    }
  }

  async function checkOut(r: Reservation) {
    if (!window.confirm(`Trả chỗ ${r.code}?`)) return;
    setBusy(r.id);
    setError('');
    setNotice('');
    try {
      await api.request(`/reservations/${r.id}/check-out`, {
        method: 'POST',
        body: {commandId: crypto.randomUUID(), expectedVersion: r.version}
      });
      setData(await load());
      setNotice(`Đã trả chỗ ${r.code}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể trả chỗ.');
    } finally {
      setBusy(null);
    }
  }

  async function fallback(r: Reservation) {
    if (!window.confirm(`Đổi ô dự phòng cho ${r.code}?`)) return;
    setBusy(r.id);
    setError('');
    setNotice('');
    try {
      await api.request(`/reservations/${r.id}/fallback`, {method: 'POST'});
      setNotice(`Đã đổi ô dự phòng ${r.code}`);
      setData(await load());
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể đổi ô.');
    } finally {
      setBusy(null);
    }
  }

  function renderStatusBadge(status: string, type: string) {
    const s = (status || '').toUpperCase();
    if (s === 'CONFIRMED') return <span className="m-pill m-pill-green">Đang giữ</span>;
    if (s === 'ACTIVE') return <span className="m-pill m-pill-blue">Đang đỗ</span>;
    if (s === 'COMPLETED') return <span className="m-pill m-pill-neutral">{type === 'PRIVATE_PARKING_ADVANCE' ? 'Đã trả' : 'Đã nhận'}</span>;
    if (s === 'CANCELLED') return <span className="m-pill m-pill-neutral">Đã hủy</span>;
    if (s === 'EXPIRED') return <span className="m-pill m-pill-red">Hết hạn</span>;
    return <span className="m-pill m-pill-neutral">{status}</span>;
  }

  function getTypeName(type: string) {
    switch (type) {
      case 'VEHICLE_IMMEDIATE': return 'Giữ xe';
      case 'VEHICLE_DIRECT_PICKUP': return 'Nhận xe';
      case 'PARKING_IMMEDIATE': return 'Giữ chỗ';
      case 'PRIVATE_PARKING_ADVANCE': return 'Đỗ định kỳ';
      default: return type.replace(/_/g, ' ');
    }
  }

  return (
    <div className="m-section-block">
      <div className="m-section-title">
        <IconParking size={14} />
        <span>Đặt chỗ của tôi</span>
      </div>

      {error && <div className="m-alert m-alert-error" role="alert">{error}</div>}
      {notice && <div className="m-alert m-alert-success" role="status">{notice}</div>}

      {data?.items.length === 0 && (
        <div className="m-empty-box">Chưa có lượt đặt chỗ</div>
      )}

      <div className="m-stack-sm">
        {data?.items.map(r => {
          const notStartedYet =
            r.type === 'PRIVATE_PARKING_ADVANCE' &&
            r.status === 'Confirmed' &&
            Boolean(r.startsAt && Date.now() < new Date(r.startsAt).getTime());
          const openTimeLabel = notStartedYet
            ? new Date(r.startsAt).toLocaleTimeString('vi-VN', {hour: '2-digit', minute: '2-digit', hour12: false})
            : null;

          return (
            <div key={r.id} className="m-schedule-card">
              <div className="m-schedule-top">
                <div className="m-schedule-id">
                  <strong>{r.code}</strong>
                  <span className="m-pill m-pill-neutral">{getTypeName(r.type)}</span>
                </div>
                {renderStatusBadge(r.status, r.type)}
              </div>

              <div className="m-schedule-meta">
                <span><IconMapPin size={12} /> {r.hubName || 'Hệ thống'}</span>
                {r.vehicleCode && <><span>·</span><span><IconCar size={12} /> {r.vehicleCode}</span></>}
                {r.parkingSpaceCode && <><span>·</span><span><IconParking size={12} /> {r.parkingSpaceCode}</span></>}
              </div>

              <div className="m-schedule-time">
                <IconClock size={12} /> {new Date(r.expiresAt).toLocaleString('vi-VN')}
              </div>

              {r.status === 'Confirmed' && (
                <div className="m-schedule-actions">
                  {r.type === 'PRIVATE_PARKING_ADVANCE' && (
                    <>
                      <button
                        type="button"
                        className="m-btn-success"
                        disabled={busy !== null || notStartedYet}
                        title={notStartedYet ? 'Chưa đến giờ nhận chỗ đỗ' : undefined}
                        onClick={() => checkIn(r)}
                      >
                        {notStartedYet && openTimeLabel ? `Nhận chỗ (${openTimeLabel})` : 'Nhận chỗ'}
                      </button>
                      <button type="button" className="m-btn-outline" disabled={busy !== null} onClick={() => fallback(r)}>
                        <IconRefresh size={13} /> Đổi ô
                      </button>
                    </>
                  )}
                  <button type="button" className="m-btn-danger-outline" disabled={busy !== null} onClick={() => cancel(r)}>
                    {busy === r.id ? '...' : 'Hủy'}
                  </button>
                </div>
              )}

              {r.type === 'PRIVATE_PARKING_ADVANCE' && r.status === 'Active' && (
                <div className="m-schedule-actions">
                  <button type="button" className="m-btn-danger" disabled={busy !== null} onClick={() => checkOut(r)}>
                    {busy === r.id ? '...' : 'Trả chỗ'}
                  </button>
                </div>
              )}
            </div>
          );
        })}
      </div>
    </div>
  );
}
