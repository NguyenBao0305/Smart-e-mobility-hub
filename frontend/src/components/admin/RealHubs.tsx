import {useEffect, useState, useRef, type FormEvent} from 'react';
import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import {ApiClient, getAllPages} from '../../api/client';
import {formatHubStatus, formatParkingStatus} from '../../utils/statusLabels';
import {IconHub, IconMapPin, IconRefresh, IconCheckCircle, IconAlertTriangle, IconParking} from '../common/Icons';

const api = new ApiClient();

export type Hub = {
  id: number;
  code: string;
  name: string;
  location: string;
  latitude: number | null;
  longitude: number | null;
  parkingCapacity: number;
  operationalStatus: string;
  version: number;
};

type Page = {
  items: Hub[];
  totalElements: number;
};

type SpaceView = {
  id: number;
  code: string;
  status: string;
  resourceVersion: number;
  allocationVersion: number;
};

interface AdminHubMapProps {
  latitude: number | '';
  longitude: number | '';
  onChange: (lat: number, lng: number) => void;
  existingHubs: Hub[];
  editingHubId?: number;
}

function AdminHubMap({
  latitude,
  longitude,
  onChange,
  existingHubs,
  editingHubId,
}: AdminHubMapProps) {
  const mapContainerRef = useRef<HTMLDivElement | null>(null);
  const mapInstanceRef = useRef<L.Map | null>(null);
  const selectedMarkerRef = useRef<L.Marker | null>(null);
  const hubsLayerRef = useRef<L.LayerGroup | null>(null);

  // Khởi tạo Leaflet Map một lần duy nhất
  useEffect(() => {
    if (!mapContainerRef.current) return;
    if (mapInstanceRef.current) return;

    const initialLat = typeof latitude === 'number' && !isNaN(latitude) ? latitude : 10.8753;
    const initialLng = typeof longitude === 'number' && !isNaN(longitude) ? longitude : 106.8006;

    const map = L.map(mapContainerRef.current, {
      center: [initialLat, initialLng],
      zoom: 14,
      zoomControl: true,
    });

    L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
      maxZoom: 19,
      attribution: '&copy; OpenStreetMap contributors | SEMH Campus EV',
    }).addTo(map);

    const hubsLayer = L.layerGroup().addTo(map);
    hubsLayerRef.current = hubsLayer;
    mapInstanceRef.current = map;

    // Bắt sự kiện click lên bản đồ để lấy tọa độ
    map.on('click', (e: L.LeafletMouseEvent) => {
      const lat = Math.round(e.latlng.lat * 1000000) / 1000000;
      const lng = Math.round(e.latlng.lng * 1000000) / 1000000;
      onChange(lat, lng);
    });

    const timer = setTimeout(() => {
      map.invalidateSize();
    }, 250);

    return () => {
      clearTimeout(timer);
      map.remove();
      mapInstanceRef.current = null;
      selectedMarkerRef.current = null;
      hubsLayerRef.current = null;
    };
  }, []);

  // Hiển thị các Hub khác hiện có trên khuôn viên để Admin dễ quan sát phân bố
  useEffect(() => {
    const layer = hubsLayerRef.current;
    if (!layer) return;
    layer.clearLayers();

    existingHubs.forEach(h => {
      if (h.id === editingHubId) return;
      if (h.latitude == null || h.longitude == null) return;

      const otherIcon = L.divIcon({
        className: 'custom-admin-other-hub-pin',
        html: `
          <div style="background:#475569;color:#ffffff;border-radius:14px;padding:3px 8px;font-size:11px;font-weight:700;display:inline-flex;align-items:center;gap:4px;box-shadow:0 2px 6px rgba(0,0,0,0.3);border:2px solid #ffffff;cursor:pointer;white-space:nowrap;">
            <span>⚡ ${h.code}</span>
          </div>
        `,
        iconSize: [64, 26],
        iconAnchor: [32, 13],
      });

      const m = L.marker([h.latitude, h.longitude], {icon: otherIcon});
      m.bindPopup(`
        <div style="padding:4px;font-family:sans-serif;">
          <strong style="color:#0f172a;font-size:13px;">${h.code} - ${h.name}</strong>
          <div style="color:#475569;font-size:12px;margin:3px 0;">${h.location}</div>
          <div style="color:#2563eb;font-size:11.5px;font-weight:600;">GPS: ${h.latitude}, ${h.longitude}</div>
        </div>
      `);
      layer.addLayer(m);
    });
  }, [existingHubs, editingHubId]);

  // Cập nhật ghim vị trí của Hub đang tạo/sửa
  useEffect(() => {
    const map = mapInstanceRef.current;
    if (!map) return;

    if (typeof latitude === 'number' && !isNaN(latitude) && typeof longitude === 'number' && !isNaN(longitude)) {
      if (selectedMarkerRef.current) {
        selectedMarkerRef.current.setLatLng([latitude, longitude]);
      } else {
        const pinIcon = L.divIcon({
          className: 'custom-selected-hub-pin',
          html: `
            <div style="background:#2563eb;color:#ffffff;border-radius:16px;padding:5px 11px;font-size:12px;font-weight:700;display:inline-flex;align-items:center;gap:5px;box-shadow:0 3px 12px rgba(37,99,235,0.45);border:2px solid #ffffff;cursor:grab;">
              <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5"><path d="M20 10c0 6-8 12-8 12s-8-6-8-12a8 8 0 0 1 16 0Z"/><circle cx="12" cy="10" r="3"/></svg>
              <span>Vị trí Hub</span>
            </div>
          `,
          iconSize: [100, 30],
          iconAnchor: [50, 15],
        });

        const m = L.marker([latitude, longitude], {
          icon: pinIcon,
          draggable: true,
        }).addTo(map);

        m.on('dragend', () => {
          const pos = m.getLatLng();
          const lat = Math.round(pos.lat * 1000000) / 1000000;
          const lng = Math.round(pos.lng * 1000000) / 1000000;
          onChange(lat, lng);
        });

        selectedMarkerRef.current = m;
      }
      map.panTo([latitude, longitude]);
    } else {
      if (selectedMarkerRef.current) {
        selectedMarkerRef.current.remove();
        selectedMarkerRef.current = null;
      }
    }
  }, [latitude, longitude, onChange]);

  return (
    <div style={{ marginTop: '10px' }}>
      <div
        ref={mapContainerRef}
        style={{
          height: '320px',
          width: '100%',
          borderRadius: '10px',
          border: '1px solid #cbd5e1',
          zIndex: 1,
        }}
      />
    </div>
  );
}

export function RealHubs() {
  const [data, setData] = useState<Page | null>(null);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);
  const [notice, setNotice] = useState('');
  const [editing, setEditing] = useState<Hub | null>(null);

  // Form states
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [location, setLocation] = useState('');
  const [capacity, setCapacity] = useState(3);
  const [latitude, setLatitude] = useState<number | ''>('');
  const [longitude, setLongitude] = useState<number | ''>('');
  const [busy, setBusy] = useState(false);
  const [showMap, setShowMap] = useState(true);

  // Xem chi tiết ô đỗ
  const [viewingSpacesHub, setViewingSpacesHub] = useState<Hub | null>(null);
  const [hubSpaces, setHubSpaces] = useState<SpaceView[]>([]);
  const [loadingSpaces, setLoadingSpaces] = useState(false);

  const formRef = useRef<HTMLFormElement | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    getAllPages<Hub>(api, '/admin/hubs', {}, controller.signal)
      .then(setData)
      .catch(e => {
        if (e instanceof Error && e.name === 'AbortError') return;
        setError(e instanceof Error ? e.message : 'Không thể tải dữ liệu');
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, []);

  function edit(h: Hub) {
    setEditing(h);
    setCode(h.code);
    setName(h.name);
    setLocation(h.location);
    setCapacity(h.parkingCapacity);
    setLatitude(h.latitude != null ? h.latitude : '');
    setLongitude(h.longitude != null ? h.longitude : '');
    setShowMap(true);
    setError('');
    setNotice('');

    // Cuộn tới form
    setTimeout(() => {
      formRef.current?.scrollIntoView({behavior: 'smooth', block: 'start'});
    }, 100);
  }

  function reset() {
    setEditing(null);
    setCode('');
    setName('');
    setLocation('');
    setCapacity(3);
    setLatitude('');
    setLongitude('');
  }

  function applyDhqgDefaults() {
    setLatitude(10.8753);
    setLongitude(106.8006);
    setNotice('Đã thiết lập tọa độ mặc định Khuôn viên ĐHQG-HCM (10.8753, 106.8006).');
  }

  async function save(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    setNotice('');

    try {
      const latVal = latitude === '' ? null : Number(latitude);
      const lngVal = longitude === '' ? null : Number(longitude);

      if (editing) {
        await api.request(`/admin/hubs/${editing.id}`, {
          method: 'PUT',
          body: {
            name,
            location,
            latitude: latVal,
            longitude: lngVal,
            maxPowerLimitKw: 100,
            expectedVersion: editing.version,
          },
        });
      } else {
        await api.request('/admin/hubs', {
          method: 'POST',
          body: {
            code,
            name,
            location,
            latitude: latVal,
            longitude: lngVal,
            parkingCapacity: capacity,
            maxPowerLimitKw: 100,
          },
        });
      }

      setData(await getAllPages<Hub>(api, '/admin/hubs'));
      reset();
      setNotice(
        editing
          ? 'Đã cập nhật thông tin và tọa độ Trạm Hub thành công.'
          : 'Đã tạo Trạm Hub mới kèm tọa độ GPS vào cơ sở dữ liệu.'
      );
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể lưu Hub.');
    } finally {
      setBusy(false);
    }
  }

  async function openSpaces(h: Hub) {
    setViewingSpacesHub(h);
    setLoadingSpaces(true);
    try {
      const list = await api.request<SpaceView[]>(`/admin/hubs/${h.id}/parking-spaces`);
      setHubSpaces(list || []);
    } catch (err) {
      setHubSpaces([]);
      setError(err instanceof Error ? err.message : 'Không thể tải danh sách ô đỗ.');
    } finally {
      setLoadingSpaces(false);
    }
  }

  async function addSpace(h: Hub) {
    const spaceCode = window.prompt('Mã ô đỗ mới:');
    if (!spaceCode?.trim()) return;
    setBusy(true);
    setError('');
    try {
      await api.request(`/admin/hubs/${h.id}/parking-spaces`, {
        method: 'POST',
        body: {code: spaceCode.trim(), expectedVersion: h.version},
      });
      setData(await getAllPages<Hub>(api, '/admin/hubs'));
      setNotice(`Đã thêm ô đỗ "${spaceCode.trim()}" cho Hub ${h.code}.`);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể thêm ô đỗ.');
    } finally {
      setBusy(false);
    }
  }

  async function decommission(h: Hub) {
    const reason = window.prompt(`Lý do ngừng khai thác ${h.code}:`);
    if (!reason?.trim()) return;
    setBusy(true);
    setError('');
    try {
      await api.request(`/admin/hubs/${h.id}/decommission`, {
        method: 'POST',
        body: {
          commandId: crypto.randomUUID(),
          expectedVersion: h.version,
          reason: reason.trim(),
        },
      });
      setData(await getAllPages<Hub>(api, '/admin/hubs'));
      setNotice(`Đã ngừng khai thác Hub ${h.code}.`);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể ngừng khai thác Hub.');
    } finally {
      setBusy(false);
    }
  }

  async function recommission(h: Hub) {
    const reasonInput = window.prompt(
      `Lý do khôi phục hoạt động Hub ${h.code}:`,
      'Admin khôi phục hoạt động cho Hub'
    );
    if (reasonInput === null) return;
    setBusy(true);
    setError('');
    try {
      await api.request(`/admin/hubs/${h.id}/recommission`, {
        method: 'POST',
        body: {
          commandId: crypto.randomUUID(),
          expectedVersion: h.version,
          reason: reasonInput.trim() || 'Admin khôi phục hoạt động cho Hub',
        },
      });
      setData(await getAllPages<Hub>(api, '/admin/hubs'));
      setNotice(`Đã khôi phục hoạt động cho Hub ${h.code}.`);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể khôi phục Hub.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="card form">
      <div style={{display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: '12px'}}>
        <div style={{display: 'flex', alignItems: 'center', gap: '10px'}}>
          <IconHub size={24} style={{color: '#2563eb'}} />
          <div>
            <h2 style={{margin: 0, fontSize: '20px', fontWeight: 700}}>Quản lý Trạm Hub (Bản đồ số)</h2>
            <p style={{margin: '2px 0 0', color: '#64748b', fontSize: '13px'}}>
              Tạo và cấu hình các Trạm Hub sạc / đỗ xe điện với tọa độ GPS trên bản đồ khuôn viên ĐHQG-HCM.
            </p>
          </div>
        </div>
        <button
          className="secondary"
          disabled={loading || busy}
          onClick={async () => {
            setLoading(true);
            try {
              setData(await getAllPages<Hub>(api, '/admin/hubs'));
              setNotice('Đã làm mới danh sách Trạm Hub.');
            } catch (e) {
              setError(e instanceof Error ? e.message : 'Không thể làm mới dữ liệu');
            } finally {
              setLoading(false);
            }
          }}
          style={{display: 'inline-flex', alignItems: 'center', gap: '6px'}}
        >
          <IconRefresh size={16} /> Làm mới
        </button>
      </div>

      {loading && <p>Đang tải dữ liệu Trạm Hub...</p>}
      {error && <p role="alert" className="error">{error}</p>}
      {notice && <p role="status" className="notice">{notice}</p>}

      {data?.items.length === 0 && <p>Chưa có Hub nào được tạo trong hệ thống.</p>}

      {data && (
        <>
          <div className="scroll">
            <table className="hubs-table">
              <thead>
                <tr>
                  <th>Mã Hub</th>
                  <th>Tên Hub</th>
                  <th>Vị trí & Tọa độ GPS</th>
                  <th>Sức chứa</th>
                  <th>Trạng thái</th>
                  <th style={{textAlign: 'right'}}>Thao tác</th>
                </tr>
              </thead>
              <tbody>
                {data.items.map(h => (
                  <tr key={h.id}>
                    <td>
                      <strong style={{color: '#0f172a'}}>{h.code}</strong>
                    </td>
                    <td>
                      <div style={{fontWeight: 600}}>{h.name}</div>
                    </td>
                    <td>
                      <div>{h.location}</div>
                      {h.latitude != null && h.longitude != null ? (
                        <div
                          style={{
                            display: 'inline-flex',
                            alignItems: 'center',
                            gap: '4px',
                            marginTop: '3px',
                            fontSize: '11.5px',
                            color: '#1d4ed8',
                            backgroundColor: '#eff6ff',
                            padding: '2px 8px',
                            borderRadius: '4px',
                            border: '1px solid #bfdbfe',
                            fontFamily: 'monospace',
                          }}
                          title={`Tọa độ GPS: ${h.latitude}, ${h.longitude}`}
                        >
                          <IconMapPin size={12} />
                          <span>
                            {Number(h.latitude).toFixed(4)}, {Number(h.longitude).toFixed(4)}
                          </span>
                        </div>
                      ) : (
                        <small style={{color: '#94a3b8', fontStyle: 'italic', display: 'block', marginTop: '2px'}}>
                          Chưa thiết lập GPS
                        </small>
                      )}
                    </td>
                    <td>
                      <button
                        type="button"
                        className="badge badge-info"
                        style={{
                          cursor: 'pointer',
                          display: 'inline-flex',
                          alignItems: 'center',
                          gap: '5px',
                          border: 'none',
                          padding: '4px 10px',
                          borderRadius: '4px',
                          fontWeight: 600,
                        }}
                        onClick={() => openSpaces(h)}
                        title="Bấm để xem danh sách ô đỗ chi tiết của Hub này"
                      >
                        <IconParking size={13} />
                        {h.parkingCapacity} ô đỗ
                      </button>
                    </td>
                    <td>
                      <span
                        className={`badge ${h.operationalStatus === 'ACTIVE' ? 'badge-success' : 'badge-neutral'}`}
                        data-status={h.operationalStatus}
                      >
                        {formatHubStatus(h.operationalStatus)}
                      </span>
                    </td>
                    <td style={{textAlign: 'right'}}>
                      <div className="hubs-actions">
                        <button className="secondary" onClick={() => edit(h)}>
                          Sửa
                        </button>
                        {h.operationalStatus === 'ACTIVE' && (
                          <>
                            <button
                              className="secondary"
                              disabled={busy}
                              onClick={() => addSpace(h)}
                            >
                              Thêm ô
                            </button>
                            <button
                              className="secondary btn-danger"
                              disabled={busy}
                              onClick={() => decommission(h)}
                            >
                              Ngừng
                            </button>
                          </>
                        )}
                        {h.operationalStatus === 'DECOMMISSIONED' && (
                          <button
                            className="btn-success"
                            disabled={busy}
                            onClick={() => recommission(h)}
                          >
                            Khôi phục
                          </button>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <form ref={formRef} onSubmit={save} style={{marginTop: '28px', borderTop: '1px solid #e2e8f0', paddingTop: '20px'}}>
            <div style={{display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: '14px'}}>
              <h3 style={{margin: 0, fontSize: '17px', fontWeight: 700}}>
                {editing ? `Sửa Hub: ${editing.code} - ${editing.name}` : 'Tạo Trạm Hub mới'}
              </h3>
              {editing && (
                <span className="badge badge-warning">Đang chỉnh sửa bản ghi ID #{editing.id}</span>
              )}
            </div>

            <div className="grid">
              <label>
                Mã Hub
                <input
                  value={code}
                  onChange={e => setCode(e.target.value)}
                  disabled={!!editing}
                  pattern="[A-Za-z0-9_-]+"
                  maxLength={20}
                  required
                  placeholder="ví dụ: HUB_KTX_A"
                />
              </label>

              <label>
                Tên Hub
                <input
                  value={name}
                  onChange={e => setName(e.target.value)}
                  maxLength={120}
                  required
                  placeholder="ví dụ: Trạm Hub KTX Khu A"
                />
              </label>

              <label>
                Địa điểm / Mô tả vị trí
                <input
                  value={location}
                  onChange={e => setLocation(e.target.value)}
                  maxLength={255}
                  required
                  placeholder="ví dụ: Ký túc xá Khu A, ĐHQG-HCM, TP. Thủ Đức"
                />
              </label>

              <label>
                Số ô đỗ
                <input
                  type="number"
                  value={capacity}
                  onChange={e => setCapacity(Number(e.target.value))}
                  disabled={!!editing}
                  min={1}
                  max={500}
                  required
                />
              </label>

              <div style={{gridColumn: '1 / -1', background: '#f8fafc', padding: '16px', borderRadius: '8px', border: '1px solid #e2e8f0', marginTop: '6px'}}>
                <div style={{display: 'flex', alignItems: 'center', justifyContent: 'space-between', flexWrap: 'wrap', gap: '8px', marginBottom: '12px'}}>
                  <div style={{display: 'flex', alignItems: 'center', gap: '6px'}}>
                    <IconMapPin size={18} style={{color: '#2563eb'}} />
                    <strong style={{fontSize: '14px', color: '#1e293b'}}>Tọa độ GPS & Bản đồ số ĐHQG-HCM</strong>
                  </div>

                  <div style={{display: 'flex', gap: '8px', flexWrap: 'wrap'}}>
                    <button
                      type="button"
                      className="secondary"
                      onClick={applyDhqgDefaults}
                      style={{fontSize: '12px', padding: '5px 10px', display: 'inline-flex', alignItems: 'center', gap: '5px'}}
                    >
                      <IconMapPin size={14} /> Tọa độ mặc định ĐHQG (10.8753, 106.8006)
                    </button>
                    <button
                      type="button"
                      className="secondary"
                      onClick={() => setShowMap(!showMap)}
                      style={{fontSize: '12px', padding: '5px 10px'}}
                    >
                      {showMap ? 'Ẩn bản đồ' : 'Mở bản đồ tương tác'}
                    </button>
                  </div>
                </div>

                <div className="grid" style={{margin: '0 0 10px 0'}}>
                  <label style={{margin: 0}}>
                    Vĩ độ (Latitude)
                    <input
                      type="number"
                      step="any"
                      placeholder="ví dụ: 10.875300"
                      value={latitude}
                      onChange={e => setLatitude(e.target.value === '' ? '' : Number(e.target.value))}
                    />
                  </label>

                  <label style={{margin: 0}}>
                    Kinh độ (Longitude)
                    <input
                      type="number"
                      step="any"
                      placeholder="ví dụ: 106.800600"
                      value={longitude}
                      onChange={e => setLongitude(e.target.value === '' ? '' : Number(e.target.value))}
                    />
                  </label>
                </div>

                {showMap && (
                  <div>
                    <div style={{fontSize: '12px', color: '#475569', marginBottom: '6px', display: 'flex', alignItems: 'center', gap: '6px'}}>
                      <span><strong>Hướng dẫn:</strong> Nhấp chuột trực tiếp lên bản đồ bên dưới để ghim vị trí Trạm Hub, hoặc kéo thả ghim để tinh chỉnh tọa độ.</span>
                    </div>
                    <AdminHubMap
                      latitude={latitude}
                      longitude={longitude}
                      onChange={(lat, lng) => {
                        setLatitude(lat);
                        setLongitude(lng);
                      }}
                      existingHubs={data.items}
                      editingHubId={editing?.id}
                    />
                  </div>
                )}
              </div>
            </div>

            <div style={{marginTop: '20px', display: 'flex', gap: '10px'}}>
              <button disabled={busy} style={{display: 'inline-flex', alignItems: 'center', gap: '6px'}}>
                <IconCheckCircle size={16} />
                {editing ? 'Cập nhật Hub' : 'Lưu Hub'}
              </button>

              {editing && (
                <button type="button" className="secondary" onClick={reset}>
                  Hủy sửa
                </button>
              )}
            </div>
          </form>
        </>
      )}

      {viewingSpacesHub && (
        <div
          role="dialog"
          aria-modal="true"
          style={{
            position: 'fixed',
            inset: 0,
            background: 'rgba(15, 23, 42, 0.6)',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            zIndex: 9999,
            padding: '20px',
          }}
          onClick={() => setViewingSpacesHub(null)}
        >
          <div
            style={{
              background: '#ffffff',
              borderRadius: '12px',
              maxWidth: '560px',
              width: '100%',
              padding: '24px',
              boxShadow: '0 20px 25px -5px rgba(0, 0, 0, 0.1)',
            }}
            onClick={e => e.stopPropagation()}
          >
            <div style={{display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '16px'}}>
              <div>
                <h3 style={{margin: 0, fontSize: '18px', color: '#0f172a'}}>
                  Danh sách ô đỗ · {viewingSpacesHub.code}
                </h3>
                <small style={{color: '#64748b'}}>{viewingSpacesHub.name}</small>
              </div>
              <button
                type="button"
                className="secondary"
                onClick={() => setViewingSpacesHub(null)}
                style={{padding: '4px 10px', fontSize: '13px'}}
              >
                ✕ Đóng
              </button>
            </div>

            {loadingSpaces ? (
              <p style={{textAlign: 'center', padding: '24px', color: '#64748b'}}>Đang tải dữ liệu ô đỗ...</p>
            ) : hubSpaces.length === 0 ? (
              <div style={{textAlign: 'center', padding: '24px', background: '#f8fafc', borderRadius: '8px', color: '#64748b'}}>
                Hub này hiện chưa có ô đỗ nào trong cơ sở dữ liệu.
              </div>
            ) : (
              <div style={{display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(90px, 1fr))', gap: '10px', maxHeight: '320px', overflowY: 'auto', padding: '4px'}}>
                {hubSpaces.map(sp => (
                  <div
                    key={sp.id}
                    style={{
                      background: sp.status === 'Available' ? '#f0fdf4' : '#fffbeb',
                      border: `1px solid ${sp.status === 'Available' ? '#bbf7d0' : '#fde68a'}`,
                      borderRadius: '8px',
                      padding: '10px 8px',
                      textAlign: 'center',
                    }}
                  >
                    <div style={{fontSize: '13px', fontWeight: 700, color: '#1e293b', marginBottom: '4px'}}>
                      {sp.code}
                    </div>
                    <span
                      data-status={sp.status}
                      style={{
                        fontSize: '10.5px',
                        fontWeight: 600,
                        color: sp.status === 'Available' ? '#15803d' : '#b45309',
                      }}
                    >
                      {formatParkingStatus(sp.status)}
                    </span>
                  </div>
                ))}
              </div>
            )}

            <div style={{marginTop: '20px', display: 'flex', justifyContent: 'space-between', alignItems: 'center', borderTop: '1px solid #e2e8f0', paddingTop: '16px'}}>
              <span style={{fontSize: '13px', color: '#64748b'}}>
                Tổng số: <strong>{hubSpaces.length}</strong> ô đỗ
              </span>
              {viewingSpacesHub.operationalStatus === 'ACTIVE' && (
                <button
                  type="button"
                  className="secondary"
                  disabled={busy}
                  onClick={() => {
                    addSpace(viewingSpacesHub).then(() => openSpaces(viewingSpacesHub));
                  }}
                  style={{fontSize: '12.5px'}}
                >
                  + Thêm ô đỗ
                </button>
              )}
            </div>
          </div>
        </div>
      )}
    </section>
  );
}
