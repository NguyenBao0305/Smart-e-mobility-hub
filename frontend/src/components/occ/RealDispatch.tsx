import {useEffect, useState, type FormEvent} from 'react';
import {ApiClient} from '../../api/client';
import {formatDispatchStatus} from '../../utils/statusLabels';
import {IconDispatch, IconHub, IconParking} from '../common/Icons';

const api = new ApiClient();

type Hub = {
  id: number;
  code: string;
  name: string;
  status: string;
};

type Resource = {
  id: number;
  code: string;
  status: string;
  readiness?: string;
  ownershipType?: string;
  batteryLevel?: number | null;
  cableConnected?: boolean;
  parkingSpaceId?: number | null;
  resourceVersion: number;
  allocationVersion: number;
};

type Detail = {
  vehicles: Resource[];
  parkingSpaces: Resource[];
};

type Order = {
  orderId: number;
  code: string;
  sourceHubId: number;
  targetHubId: number;
  status: string;
  vehicleCount: number;
};

type Pair = {
  vehicle: Resource;
  space: Resource;
  sourceSpace: Resource;
};

export function RealDispatch() {
  const [hubs, setHubs] = useState<Hub[]>([]);
  const [orders, setOrders] = useState<Order[]>([]);
  const [source, setSource] = useState('');
  const [target, setTarget] = useState('');
  const [src, setSrc] = useState<Detail | null>(null);
  const [dst, setDst] = useState<Detail | null>(null);
  const [vehicle, setVehicle] = useState('');
  const [space, setSpace] = useState('');
  const [pairs, setPairs] = useState<Pair[]>([]);
  const [note, setNote] = useState('');
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(false);

  async function load() {
    const [h, o] = await Promise.all([
      api.request<{hubs: Hub[]}>('/occ/monitoring/overview'),
      api.request<{items: Order[]}>('/occ/dispatch-orders')
    ]);
    setHubs(h.hubs.filter(x => x.status === 'ACTIVE'));
    setOrders(o.items);
  }

  useEffect(() => {
    load().catch(e => setError(e.message));
  }, []);

  useEffect(() => {
    if (!source) {
      setSrc(null);
      return;
    }
    const c = new AbortController();
    api.request<Detail>(`/occ/monitoring/hubs/${source}/resources`, {signal: c.signal})
      .then(d => {
        setSrc(d);
        setVehicle('');
      })
      .catch(e => {
        if (e.name !== 'AbortError') setError(e.message);
      });
    return () => c.abort();
  }, [source, orders]);

  useEffect(() => {
    if (!target) {
      setDst(null);
      return;
    }
    const c = new AbortController();
    api.request<Detail>(`/occ/monitoring/hubs/${target}/resources`, {signal: c.signal})
      .then(d => {
        setDst(d);
        setSpace('');
      })
      .catch(e => {
        if (e.name !== 'AbortError') setError(e.message);
      });
    return () => c.abort();
  }, [target, orders]);

  function add() {
    const v = src?.vehicles.find(x => String(x.id) === vehicle);
    const p = dst?.parkingSpaces.find(x => String(x.id) === space);
    const sourceSpace = src?.parkingSpaces.find(x => x.id === v?.parkingSpaceId);

    if (!v || !p || !sourceSpace) {
      setError('Phương tiện cần có ô đỗ nguồn xác định.');
      return;
    }
    if (pairs.some(x => x.vehicle.id === v.id || x.space.id === p.id)) {
      setError('Phương tiện hoặc ô đỗ này đã có trong danh sách điều phối.');
      return;
    }
    setPairs([...pairs, {vehicle: v, space: p, sourceSpace}]);
    setVehicle('');
    setSpace('');
    setError('');
  }

  async function dispatch(e: FormEvent) {
    e.preventDefault();
    if (!pairs.length) return;
    setBusy(true);
    setError('');
    setNotice('');
    try {
      await api.request('/occ/dispatch-orders', {
        method: 'POST',
        body: {
          commandId: crypto.randomUUID(),
          sourceHubId: Number(source),
          targetHubId: Number(target),
          vehicleIds: pairs.map(x => x.vehicle.id),
          targetSpaceIds: pairs.map(x => x.space.id),
          versions: pairs.flatMap(({vehicle: v, space: p, sourceSpace: s}) => [
            {
              resourceType: 'VEHICLE',
              resourceId: v.id,
              expectedResourceVersion: v.resourceVersion,
              expectedAllocationVersion: v.allocationVersion
            },
            ...([s, p].map(x => ({
              resourceType: 'PARKING_SPACE',
              resourceId: x.id,
              expectedResourceVersion: x.resourceVersion,
              expectedAllocationVersion: x.allocationVersion
            })))
          ]),
          note
        }
      });
      setPairs([]);
      setNote('');
      await load();
      setNotice(`Đã ban hành lệnh điều phối thành công cho ${pairs.length} xe.`);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể thực hiện lệnh điều phối.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="card form">
      <h2>Lập Lệnh Điều Phối Phương Tiện (Fleet Dispatch)</h2>
      <p className="student-subtitle">
        Giao dịch nguyên tử (Atomic Multi-Resource Transaction): Đảm bảo giải phóng ô đỗ nguồn và giữ ô đỗ đích đồng thời. Nếu một tài nguyên phát sinh xung đột khóa, toàn bộ lệnh sẽ rollback an toàn.
      </p>

      {error && <p className="catalog-error" role="alert">{error}</p>}
      {notice && <p className="catalog-notice" role="status">{notice}</p>}

      <form onSubmit={dispatch}>
        <div className="grid">
          <label>
            Trạm Hub nguồn *
            <select
              value={source}
              onChange={e => {
                setSource(e.target.value);
                setTarget('');
                setPairs([]);
              }}
              required
            >
              <option value="">-- Chọn Hub nguồn --</option>
              {hubs.map(h => (
                <option key={h.id} value={h.id}>
                  {h.code} · {h.name}
                </option>
              ))}
            </select>
          </label>

          <label>
            Trạm Hub đích *
            <select
              value={target}
              onChange={e => {
                setTarget(e.target.value);
                setPairs([]);
              }}
              required
            >
              <option value="">-- Chọn Hub đích --</option>
              {hubs
                .filter(h => String(h.id) !== source)
                .map(h => (
                  <option key={h.id} value={h.id}>
                    {h.code} · {h.name}
                  </option>
                ))}
            </select>
          </label>

          <label>
            Phương tiện đủ điều kiện điều phối
            <select value={vehicle} onChange={e => setVehicle(e.target.value)}>
              <option value="">-- Chọn xe (Pin ≥ 30%, Sẵn sàng, Đã xác minh) --</option>
              {src?.vehicles
                .filter(
                  v =>
                    v.status === 'Available' &&
                    v.readiness === 'VERIFIED' &&
                    v.ownershipType === 'SHARED' &&
                    (v.batteryLevel ?? -1) >= 30 &&
                    !v.cableConnected &&
                    !pairs.some(x => x.vehicle.id === v.id)
                )
                .map(v => (
                  <option key={v.id} value={v.id}>
                    {v.code} · Pin {v.batteryLevel}%
                  </option>
                ))}
            </select>
          </label>

          <label>
            Ô đỗ còn trống tại Hub đích
            <select value={space} onChange={e => setSpace(e.target.value)}>
              <option value="">-- Chọn ô đỗ trống --</option>
              {dst?.parkingSpaces
                .filter(p => p.status === 'Available' && !pairs.some(x => x.space.id === p.id))
                .map(p => (
                  <option key={p.id} value={p.id}>
                    {p.code}
                  </option>
                ))}
            </select>
          </label>

          <label style={{gridColumn: '1 / -1'}}>
            Ghi chú điều phối (Lý do tác chiến)
            <input
              value={note}
              onChange={e => setNote(e.target.value)}
              placeholder="VD: Tái cân bằng đội xe phục vụ giờ cao điểm..."
              maxLength={1000}
            />
          </label>
        </div>

        <button
          type="button"
          className="secondary"
          disabled={!vehicle || !space || busy}
          onClick={add}
          style={{marginBottom: '20px'}}
        >
          + Thêm cặp xe và ô đỗ vào lệnh
        </button>

        <h3>Danh sách điều phối ({pairs.length} cặp)</h3>
        {pairs.length === 0 ? (
          <p style={{color: '#64748b', fontStyle: 'italic'}}>Chưa có phương tiện nào trong danh sách điều phối.</p>
        ) : (
          <div style={{display: 'flex', flexDirection: 'column', gap: '8px', marginBottom: '20px'}}>
            {pairs.map(({vehicle: v, space: p}) => (
              <div key={v.id} style={{background: '#f8fafc', padding: '10px 14px', borderRadius: '8px', border: '1px solid #cbd5e1', display: 'flex', justifyContent: 'space-between', alignItems: 'center'}}>
                <span>
                  Xe: <strong>{v.code}</strong> (từ ô {v.parkingSpaceId}) → Ô đích: <strong>{p.code}</strong>
                </span>
                <button
                  type="button"
                  className="secondary"
                  style={{padding: '4px 10px', fontSize: '12px'}}
                  onClick={() => setPairs(pairs.filter(x => x.vehicle.id !== v.id))}
                >
                  Bỏ chọn
                </button>
              </div>
            ))}
          </div>
        )}

        <button disabled={busy || pairs.length === 0}>
          <IconDispatch size={16} /> Thi hành lệnh điều phối ({pairs.length} xe)
        </button>
      </form>

      <h3 style={{marginTop: '32px'}}>Nhật ký Lệnh Điều Phối Gần Đây</h3>
      {orders.length === 0 ? (
        <p style={{color: '#64748b', fontStyle: 'italic'}}>Chưa có lệnh điều phối nào được ghi nhận.</p>
      ) : (
        <div style={{display: 'flex', flexDirection: 'column', gap: '8px', marginTop: '12px'}}>
          {orders.map(o => (
            <div key={o.orderId} style={{background: '#ffffff', padding: '12px 16px', borderRadius: '8px', border: '1px solid #e2e8f0', display: 'flex', justifyContent: 'space-between', alignItems: 'center'}}>
              <div>
                <strong>{o.code}</strong> · Hub #{o.sourceHubId} → Hub #{o.targetHubId} · Số lượng: {o.vehicleCount} xe
              </div>
              <span className={`badge ${o.status === 'COMPLETED' ? 'badge-success' : 'badge-neutral'}`} data-status={o.status}>
                {formatDispatchStatus(o.status)}
              </span>
            </div>
          ))}
        </div>
      )}
    </section>
  );
}
