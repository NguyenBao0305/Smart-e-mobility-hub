import React, { useEffect, useRef, useState } from 'react';
import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import { ApiClient } from '../../api/client';
import {
  IconBattery,
  IconMapPin,
  IconCar,
  IconParking,
  IconCheckCircle,
  IconAlertTriangle,
  IconArrowRight,
  IconRefresh
} from '../common/Icons';

const api = new ApiClient();

export interface HubOption {
  id: number;
  code: string;
  name: string;
  location: string;
  latitude: number | null;
  longitude: number | null;
}

export interface VehicleRecommendation {
  id: number;
  code: string;
  vehicleType: string;
  hubId: number | null;
  hubName: string | null;
  batteryLevel: number | null;
  status: string;
  isPickupEligible: boolean;
  eligibilityReason: string;
  observedAt: string | null;
  resourceVersion: number;
  allocationVersion: number;
}

export interface JourneyHubInfo {
  id: number;
  code: string;
  name: string;
  location: string;
  latitude: number | null;
  longitude: number | null;
  distanceMeters: number | null;
  availableVehicles: number;
  availableParkingSpaces: number;
}

export interface JourneyRecommendation {
  status: string;
  message: string;
  originHub: JourneyHubInfo | null;
  destinationHub: JourneyHubInfo | null;
  recommendedVehicle: VehicleRecommendation | null;
  tripDistanceKm: number;
  estimatedMinutes: number;
  alternativeOriginHubs: JourneyHubInfo[];
  alternativeDestinationHubs: JourneyHubInfo[];
}

export interface CustomCoord {
  lat: number;
  lng: number;
  label?: string;
}

interface JourneyMapProps {
  currentUser?: {
    fullName: string;
    role: string;
    email?: string;
  } | null;
  onReserve: (vehicle: VehicleRecommendation, destinationHubId?: number | null) => Promise<void>;
  onPickup: (vehicle: VehicleRecommendation) => Promise<void>;
  reservingId: number | null;
}

function createHubDivIcon(code: string, isOrigin: boolean, isDest: boolean) {
  let markerClass = 'hub-marker-default';
  let badgeLabel = code;
  if (isOrigin) {
    markerClass = 'hub-marker-origin';
    badgeLabel = `${code} (Đi)`;
  } else if (isDest) {
    markerClass = 'hub-marker-dest';
    badgeLabel = `${code} (Đến)`;
  }

  const html = `
    <div class="map-hub-pin-wrapper ${markerClass}">
      <div class="map-hub-pin-bubble">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round">
          <circle cx="12" cy="12" r="3" />
          <path d="M12 2v4" />
          <path d="M12 18v4" />
          <path d="m4.93 4.93 2.83 2.83" />
          <path d="m16.24 16.24 2.83 2.83" />
          <path d="M2 12h4" />
          <path d="M18 12h4" />
        </svg>
      </div>
      <div class="map-hub-pin-tag">${badgeLabel}</div>
    </div>
  `;

  return L.divIcon({
    className: 'custom-leaflet-div-icon',
    html,
    iconSize: [48, 52],
    iconAnchor: [24, 46],
    popupAnchor: [0, -44]
  });
}

function createPointDivIcon(label: string, type: 'origin' | 'dest' | 'user') {
  let badgeClass = 'point-marker-origin';
  let iconText = 'A';
  if (type === 'dest') {
    badgeClass = 'point-marker-dest';
    iconText = 'B';
  } else if (type === 'user') {
    badgeClass = 'point-marker-user';
    iconText = 'GPS';
  }

  const html = `
    <div class="map-point-pin-wrapper ${badgeClass}">
      <div class="map-point-pin-bubble">
        <span>${iconText}</span>
      </div>
      <div class="map-point-pin-tag">${label}</div>
    </div>
  `;

  return L.divIcon({
    className: 'custom-leaflet-div-icon',
    html,
    iconSize: [44, 48],
    iconAnchor: [22, 44],
    popupAnchor: [0, -42]
  });
}

export function JourneyMap({
  currentUser,
  onReserve,
  onPickup,
  reservingId
}: JourneyMapProps) {
  const mapContainerRef = useRef<HTMLDivElement | null>(null);
  const mapInstanceRef = useRef<L.Map | null>(null);
  const hubLayerRef = useRef<L.LayerGroup | null>(null);
  const routeLayerRef = useRef<L.LayerGroup | null>(null);
  const pointLayerRef = useRef<L.LayerGroup | null>(null);
  const tileLayerRef = useRef<L.TileLayer | null>(null);

  const [mapLayer, setMapLayer] = useState<'satellite' | 'standard'>('satellite');
  const [hubs, setHubs] = useState<HubOption[]>([]);
  const [loadingHubs, setLoadingHubs] = useState(false);

  const [originHubId, setOriginHubId] = useState<string>('');
  const [destHubId, setDestHubId] = useState<string>('');
  const [originCoords, setOriginCoords] = useState<CustomCoord | null>(null);
  const [destCoords, setDestCoords] = useState<CustomCoord | null>(null);
  const [userLocation, setUserLocation] = useState<CustomCoord | null>(null);

  const [vehicleType, setVehicleType] = useState<string>('');
  const [clickMode, setClickMode] = useState<'origin' | 'dest'>('origin');

  const [planning, setPlanning] = useState(false);
  const [planError, setPlanError] = useState<string>('');
  const [planNotice, setPlanNotice] = useState<string>('');
  const [recommendation, setRecommendation] = useState<JourneyRecommendation | null>(null);

  const clickModeRef = useRef(clickMode);
  clickModeRef.current = clickMode;

  useEffect(() => {
    const controller = new AbortController();
    setLoadingHubs(true);
    api.request<HubOption[]>('/catalog/hubs', { signal: controller.signal })
      .then(res => setHubs(res || []))
      .catch(e => {
        if (e instanceof Error && e.name === 'AbortError') return;
        setPlanError('Không thể tải danh sách Hub.');
      })
      .finally(() => setLoadingHubs(false));
    return () => controller.abort();
  }, []);

  useEffect(() => {
    if (!mapContainerRef.current) return;
    if (mapInstanceRef.current) return;

    const map = L.map(mapContainerRef.current, {
      center: [10.875, 106.795],
      zoom: 14,
      zoomControl: true
    });

    const initialTile = L.tileLayer(
      'https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}',
      {
        maxZoom: 19,
        attribution: 'Esri | SEMHub'
      }
    ).addTo(map);
    tileLayerRef.current = initialTile;

    const hubGroup = L.layerGroup().addTo(map);
    const pointGroup = L.layerGroup().addTo(map);
    const routeGroup = L.layerGroup().addTo(map);

    hubLayerRef.current = hubGroup;
    pointLayerRef.current = pointGroup;
    routeLayerRef.current = routeGroup;
    mapInstanceRef.current = map;

    map.on('click', (e: L.LeafletMouseEvent) => {
      const { lat, lng } = e.latlng;
      const roundedLat = Math.round(lat * 10000) / 10000;
      const roundedLng = Math.round(lng * 10000) / 10000;

      if (clickModeRef.current === 'origin') {
        setOriginCoords({ lat, lng, label: `Điểm A [${roundedLat}, ${roundedLng}]` });
        setOriginHubId('');
        setPlanNotice(`Đã chọn điểm đi A`);
        setClickMode('dest');
      } else {
        setDestCoords({ lat, lng, label: `Điểm B [${roundedLat}, ${roundedLng}]` });
        setDestHubId('');
        setPlanNotice(`Đã chọn điểm đến B`);
      }
    });

    setTimeout(() => map.invalidateSize(), 250);

    return () => {
      map.remove();
      mapInstanceRef.current = null;
    };
  }, []);

  function handleSwitchMapLayer(layer: 'satellite' | 'standard') {
    if (layer === mapLayer || !mapInstanceRef.current) return;
    setMapLayer(layer);

    if (tileLayerRef.current) {
      mapInstanceRef.current.removeLayer(tileLayerRef.current);
    }

    const newTile = L.tileLayer(
      layer === 'satellite'
        ? 'https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}'
        : 'https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png',
      {
        maxZoom: 19,
        attribution: layer === 'satellite' ? 'Esri | SEMHub' : 'OSM | SEMHub'
      }
    ).addTo(mapInstanceRef.current);

    newTile.bringToBack();
    tileLayerRef.current = newTile;
  }

  useEffect(() => {
    if (!mapInstanceRef.current || !hubLayerRef.current) return;
    const hubGroup = hubLayerRef.current;
    hubGroup.clearLayers();

    hubs.forEach(h => {
      if (h.latitude === null || h.longitude === null) return;

      const isOrigin = originHubId === String(h.id);
      const isDest = destHubId === String(h.id);
      const icon = createHubDivIcon(h.code, isOrigin, isDest);
      const marker = L.marker([h.latitude, h.longitude], { icon });

      const popupContent = document.createElement('div');
      popupContent.className = 'map-popup-card';
      popupContent.innerHTML = `
        <div class="popup-title">${h.code} · ${h.name}</div>
        <div class="popup-meta">${h.location}</div>
        <div class="popup-actions">
          <button type="button" class="popup-btn-origin">Điểm đi</button>
          <button type="button" class="popup-btn-dest">Điểm đến</button>
        </div>
      `;

      const btnOrigin = popupContent.querySelector('.popup-btn-origin');
      const btnDest = popupContent.querySelector('.popup-btn-dest');

      btnOrigin?.addEventListener('click', () => {
        setOriginHubId(String(h.id));
        setOriginCoords(null);
        setPlanNotice(`Điểm đi: ${h.code}`);
        marker.closePopup();
      });

      btnDest?.addEventListener('click', () => {
        setDestHubId(String(h.id));
        setDestCoords(null);
        setPlanNotice(`Điểm đến: ${h.code}`);
        marker.closePopup();
      });

      marker.bindPopup(popupContent);
      hubGroup.addLayer(marker);
    });
  }, [hubs, originHubId, destHubId]);

  useEffect(() => {
    if (!mapInstanceRef.current || !pointLayerRef.current) return;
    const pointGroup = pointLayerRef.current;
    pointGroup.clearLayers();

    if (originCoords) {
      const isUserGps = userLocation && originCoords.lat === userLocation.lat && originCoords.lng === userLocation.lng;
      const icon = createPointDivIcon(isUserGps ? 'Bạn' : 'A', isUserGps ? 'user' : 'origin');
      const marker = L.marker([originCoords.lat, originCoords.lng], { icon });
      pointGroup.addLayer(marker);
    }

    if (destCoords) {
      const icon = createPointDivIcon('B', 'dest');
      const marker = L.marker([destCoords.lat, destCoords.lng], { icon });
      pointGroup.addLayer(marker);
    }
  }, [originCoords, destCoords, userLocation]);

  useEffect(() => {
    if (!mapInstanceRef.current || !routeLayerRef.current) return;
    const routeGroup = routeLayerRef.current;
    routeGroup.clearLayers();

    if (!recommendation) return;

    const { originHub, destinationHub, tripDistanceKm, estimatedMinutes } = recommendation;
    const bounds = L.latLngBounds([]);

    if (originHub?.latitude && originHub?.longitude && destinationHub?.latitude && destinationHub?.longitude) {
      const routeLatLngs: [number, number][] = [
        [originHub.latitude, originHub.longitude],
        [destinationHub.latitude, destinationHub.longitude]
      ];

      routeGroup.addLayer(L.polyline(routeLatLngs, {
        color: '#091e3a',
        weight: 8,
        opacity: 0.75,
        lineCap: 'round'
      }));

      const hubRoute = L.polyline(routeLatLngs, {
        color: '#06b6d4',
        weight: 4.5,
        opacity: 0.98,
        dashArray: '8, 8',
        lineCap: 'round'
      });

      hubRoute.bindPopup(`<strong>${originHub.code} → ${destinationHub.code}</strong><br/>${tripDistanceKm} km · ~${estimatedMinutes} phút`);
      routeGroup.addLayer(hubRoute);
      bounds.extend([originHub.latitude, originHub.longitude]);
      bounds.extend([destinationHub.latitude, destinationHub.longitude]);

      if (originCoords) {
        routeGroup.addLayer(L.polyline(
          [[originCoords.lat, originCoords.lng], [originHub.latitude, originHub.longitude]],
          { color: '#10b981', weight: 3.5, dashArray: '4, 6', opacity: 0.95 }
        ));
        bounds.extend([originCoords.lat, originCoords.lng]);
      }

      if (destCoords) {
        routeGroup.addLayer(L.polyline(
          [[destinationHub.latitude, destinationHub.longitude], [destCoords.lat, destCoords.lng]],
          { color: '#f59e0b', weight: 3.5, dashArray: '4, 6', opacity: 0.95 }
        ));
        bounds.extend([destCoords.lat, destCoords.lng]);
      }

      if (bounds.isValid()) {
        mapInstanceRef.current.fitBounds(bounds, { padding: [40, 40], maxZoom: 16 });
      }
    }
  }, [recommendation, originCoords, destCoords]);

  function handleGetMyLocation() {
    if (!navigator.geolocation) {
      setPlanError('Trình duyệt không hỗ trợ GPS.');
      return;
    }

    setPlanNotice('Đang định vị GPS...');
    navigator.geolocation.getCurrentPosition(
      pos => {
        const { latitude, longitude } = pos.coords;
        const userPt = { lat: latitude, lng: longitude, label: 'GPS' };
        setUserLocation(userPt);
        setOriginCoords(userPt);
        setOriginHubId('');
        setPlanNotice('Đã lấy vị trí GPS');
        setClickMode('dest');
        if (mapInstanceRef.current) {
          mapInstanceRef.current.setView([latitude, longitude], 15);
        }
      },
      () => {
        setPlanError('Không lấy được GPS. Hãy chạm bản đồ.');
      },
      { enableHighAccuracy: true, timeout: 10000 }
    );
  }

  function handleSwapPoints() {
    const tempHubId = originHubId;
    const tempCoords = originCoords;
    setOriginHubId(destHubId);
    setOriginCoords(destCoords);
    setDestHubId(tempHubId);
    setDestCoords(tempCoords);
  }

  async function handleFindJourneyPlan(e?: React.FormEvent) {
    if (e) e.preventDefault();
    setPlanError('');
    setPlanNotice('');
    setPlanning(true);

    const query: Record<string, string | number> = {};
    if (originHubId) query.originHubId = originHubId;
    else if (originCoords) {
      query.originLat = originCoords.lat;
      query.originLng = originCoords.lng;
    }

    if (destHubId) query.destHubId = destHubId;
    else if (destCoords) {
      query.destLat = destCoords.lat;
      query.destLng = destCoords.lng;
    }

    if (vehicleType) query.vehicleType = vehicleType;

    try {
      const res = await api.request<JourneyRecommendation>('/catalog/journey-plan', { query });
      setRecommendation(res);

      if (res.status === 'OK') {
        setPlanNotice('');
      } else if (res.status === 'NO_PARKING_AT_DESTINATION' || res.status === 'NO_VEHICLE_AT_ORIGIN') {
        setPlanError(res.message);
      } else {
        setPlanNotice(res.message);
      }
    } catch (err) {
      setPlanError(err instanceof Error ? err.message : 'Lỗi lập lộ trình.');
      setRecommendation(null);
    } finally {
      setPlanning(false);
    }
  }

  function handleSelectAltHub(altHubId: number, type: 'origin' | 'dest') {
    if (type === 'dest') {
      setDestHubId(String(altHubId));
      setDestCoords(null);
    } else {
      setOriginHubId(String(altHubId));
      setOriginCoords(null);
    }
    setTimeout(() => handleFindJourneyPlan(), 150);
  }

  function handleResetPlan() {
    setOriginHubId('');
    setDestHubId('');
    setOriginCoords(null);
    setDestCoords(null);
    setUserLocation(null);
    setVehicleType('');
    setRecommendation(null);
    setPlanError('');
    setPlanNotice('');
    setClickMode('origin');

    if (routeLayerRef.current) routeLayerRef.current.clearLayers();
    if (pointLayerRef.current) pointLayerRef.current.clearLayers();
    if (mapInstanceRef.current) {
      mapInstanceRef.current.setView([10.875, 106.795], 14);
    }
  }

  const isEligibleUser = !!currentUser && ['Student', 'PrivateEVOwner'].includes(currentUser.role);

  return (
    <div className="m-stack">
      {/* Compact Route Form Card */}
      <form onSubmit={handleFindJourneyPlan} className="m-card m-journey-card">
        <div className="m-journey-endpoints">
          <div className="m-endpoint-row">
            <span className="dot-indicator dot-origin" />
            <select
              aria-label="Điểm xuất phát"
              value={originHubId}
              onChange={e => {
                setOriginHubId(e.target.value);
                setOriginCoords(null);
              }}
            >
              <option value="">
                {originCoords ? `Ghim A [${originCoords.lat.toFixed(3)}, ${originCoords.lng.toFixed(3)}]` : 'Điểm đi (Hub hoặc chạm bản đồ)'}
              </option>
              {hubs.map(h => (
                <option key={h.id} value={h.id}>
                  {h.code} · {h.name}
                </option>
              ))}
            </select>
            <button
              type="button"
              className="m-gps-pill"
              onClick={handleGetMyLocation}
              title="Vị trí GPS"
            >
              <IconMapPin size={13} /> GPS
            </button>
          </div>

          <div className="m-endpoint-row">
            <span className="dot-indicator dot-dest" />
            <select
              aria-label="Điểm đến"
              value={destHubId}
              onChange={e => {
                setDestHubId(e.target.value);
                setDestCoords(null);
              }}
            >
              <option value="">
                {destCoords ? `Ghim B [${destCoords.lat.toFixed(3)}, ${destCoords.lng.toFixed(3)}]` : 'Điểm đến (Hub hoặc chạm bản đồ)'}
              </option>
              {hubs.map(h => (
                <option key={h.id} value={h.id}>
                  {h.code} · {h.name}
                </option>
              ))}
            </select>
            <button
              type="button"
              className="m-swap-pill"
              onClick={handleSwapPoints}
              title="Đảo chiều"
              aria-label="Đảo chiều"
            >
              ⇅
            </button>
          </div>
        </div>

        <div className="m-journey-actions-row">
          <div className="m-pill-group" role="group" aria-label="Lọc nhanh dòng xe">
            <button
              type="button"
              className={`m-filter-pill ${vehicleType === '' ? 'active' : ''}`}
              onClick={() => setVehicleType('')}
            >
              Tất cả
            </button>
            <button
              type="button"
              className={`m-filter-pill ${vehicleType === 'E_SCOOTER' ? 'active' : ''}`}
              onClick={() => setVehicleType('E_SCOOTER')}
            >
              Xe máy
            </button>
            <button
              type="button"
              className={`m-filter-pill ${vehicleType === 'E_BIKE' ? 'active' : ''}`}
              onClick={() => setVehicleType('E_BIKE')}
            >
              Xe đạp
            </button>
          </div>

          <button type="submit" className="m-btn-primary m-find-btn" disabled={planning}>
            {planning ? 'Đang tìm...' : 'Tìm lộ trình'}
          </button>

          <button
            type="button"
            className="m-icon-round-btn"
            onClick={handleResetPlan}
            title="Đặt lại"
            aria-label="Đặt lại"
          >
            <IconRefresh size={14} />
          </button>
        </div>

        {/* Pin A / B quick selector */}
        <div className="m-pin-bar">
          <span className="m-pin-label">Chạm bản đồ:</span>
          <button
            type="button"
            className={`mode-btn ${clickMode === 'origin' ? 'active-origin' : ''}`}
            onClick={() => setClickMode('origin')}
          >
            <span className="mode-badge-origin">A</span> Đi
          </button>
          <button
            type="button"
            className={`mode-btn ${clickMode === 'dest' ? 'active-dest' : ''}`}
            onClick={() => setClickMode('dest')}
          >
            <span className="mode-badge-dest">B</span> Đến
          </button>
        </div>
      </form>

      {planError && <div className="m-alert m-alert-error">{planError}</div>}
      {planNotice && !planError && <div className="m-alert m-alert-info">{planNotice}</div>}

      {/* Map View */}
      <div className="map-view-wrapper m-map-box">
        <div ref={mapContainerRef} className="leaflet-map-container" />
        <div className="map-layer-switcher" role="radiogroup" aria-label="Bản đồ">
          <button
            type="button"
            className={`map-layer-btn ${mapLayer === 'satellite' ? 'active' : ''}`}
            onClick={() => handleSwitchMapLayer('satellite')}
          >
            Vệ tinh
          </button>
          <button
            type="button"
            className={`map-layer-btn ${mapLayer === 'standard' ? 'active' : ''}`}
            onClick={() => handleSwitchMapLayer('standard')}
          >
            Bản đồ
          </button>
        </div>
        {loadingHubs && <div className="map-overlay-loading">Đang tải Hub...</div>}
      </div>

      {/* Trip Recommendation Card */}
      {recommendation && (
        <div className="m-card m-trip-plan">
          <div className="m-plan-head">
            <span className={`m-pill ${recommendation.status === 'OK' ? 'm-pill-green' : recommendation.status === 'NO_PARKING_AT_DESTINATION' ? 'm-pill-amber' : 'm-pill-red'}`}>
              {recommendation.status === 'OK' && <><IconCheckCircle size={13} /> Khả thi</>}
              {recommendation.status === 'NO_PARKING_AT_DESTINATION' && <><IconAlertTriangle size={13} /> Đích hết chỗ</>}
              {recommendation.status === 'NO_VEHICLE_AT_ORIGIN' && <><IconAlertTriangle size={13} /> Hết xe</>}
            </span>

            <div className="m-plan-metrics">
              <strong>{recommendation.tripDistanceKm} km</strong>
              <span>·</span>
              <strong>~{recommendation.estimatedMinutes} phút</strong>
            </div>
          </div>

          <div className="m-plan-route">
            <div className="m-plan-hub origin">
              <div className="m-plan-hub-code">{recommendation.originHub?.code || '--'}</div>
              <div className="m-plan-hub-name">{recommendation.originHub?.name || 'Chưa rõ'}</div>
              <span className="m-pill m-pill-green">
                <IconCar size={12} /> {recommendation.originHub?.availableVehicles ?? 0} xe
              </span>
            </div>

            <IconArrowRight size={18} className="m-plan-arrow" />

            <div className="m-plan-hub dest">
              <div className="m-plan-hub-code">{recommendation.destinationHub?.code || '--'}</div>
              <div className="m-plan-hub-name">{recommendation.destinationHub?.name || 'Chưa rõ'}</div>
              <span className={`m-pill ${recommendation.destinationHub?.availableParkingSpaces ? 'm-pill-blue' : 'm-pill-red'}`}>
                <IconParking size={12} /> {recommendation.destinationHub?.availableParkingSpaces ?? 0} chỗ
              </span>
            </div>
          </div>

          {recommendation.recommendedVehicle ? (
            <div className="m-rec-vehicle">
              <div className="m-rec-vehicle-top">
                <div>
                  <span className="m-vehicle-code">{recommendation.recommendedVehicle.code}</span>
                  <span className="m-pill m-pill-neutral" style={{marginLeft: '6px'}}>
                    {recommendation.recommendedVehicle.vehicleType === 'E_BIKE' ? 'Xe đạp' : 'Xe máy'}
                  </span>
                </div>
                <span className={`m-battery-chip ${(recommendation.recommendedVehicle.batteryLevel ?? 0) >= 70 ? 'good' : (recommendation.recommendedVehicle.batteryLevel ?? 0) >= 30 ? 'medium' : 'low'}`}>
                  <IconBattery size={14} /> {recommendation.recommendedVehicle.batteryLevel ?? '--'}%
                </span>
              </div>

              {isEligibleUser && (
                <div className="m-vehicle-actions">
                  <button
                    type="button"
                    className="m-btn-outline"
                    disabled={reservingId !== null}
                    onClick={() => onReserve(recommendation.recommendedVehicle!, recommendation.destinationHub?.id ?? null)}
                  >
                    {reservingId === recommendation.recommendedVehicle.id ? '...' : 'Giữ xe'}
                  </button>
                  <button
                    type="button"
                    className="m-btn-primary"
                    disabled={reservingId !== null}
                    onClick={() => onPickup(recommendation.recommendedVehicle!)}
                  >
                    {reservingId === recommendation.recommendedVehicle.id ? '...' : 'Thuê ngay'}
                  </button>
                </div>
              )}
            </div>
          ) : (
            <div className="m-role-hint">Không có xe đạt chuẩn pin ≥ 25%</div>
          )}

          {recommendation.status === 'NO_PARKING_AT_DESTINATION' && recommendation.alternativeDestinationHubs?.length > 0 && (
            <div className="m-alt-list">
              <div className="m-alt-title">Trạm trả thay thế:</div>
              {recommendation.alternativeDestinationHubs.map(alt => (
                <div key={alt.id} className="m-alt-row">
                  <div>
                    <strong>{alt.code}</strong> · {alt.name}
                    <div className="m-alt-sub">{alt.availableParkingSpaces} ô trống</div>
                  </div>
                  <button type="button" className="m-btn-outline" onClick={() => handleSelectAltHub(alt.id, 'dest')}>
                    Chọn
                  </button>
                </div>
              ))}
            </div>
          )}

          {recommendation.status === 'NO_VEHICLE_AT_ORIGIN' && recommendation.alternativeOriginHubs?.length > 0 && (
            <div className="m-alt-list">
              <div className="m-alt-title">Trạm lấy xe thay thế:</div>
              {recommendation.alternativeOriginHubs.map(alt => (
                <div key={alt.id} className="m-alt-row">
                  <div>
                    <strong>{alt.code}</strong> · {alt.name}
                    <div className="m-alt-sub">{alt.availableVehicles} xe trống</div>
                  </div>
                  <button type="button" className="m-btn-outline" onClick={() => handleSelectAltHub(alt.id, 'origin')}>
                    Chọn
                  </button>
                </div>
              ))}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
