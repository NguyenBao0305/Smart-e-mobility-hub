import {useEffect, useMemo, useState, type FormEvent, type MouseEvent} from 'react';
import {Link} from 'react-router-dom';
import {ApiClient} from '../../api/client';
import {formatSimulationStatus} from '../../utils/statusLabels';
import {
  IconAlertTriangle,
  IconBattery,
  IconCheckCircle,
  IconClock,
  IconFilter,
  IconHub,
  IconPlug,
  IconRefresh,
  IconSimulation
} from '../common/Icons';
import './RealSimulation.css';

const api = new ApiClient();

type Hub = {
  id: number;
  code: string;
  name: string;
  status?: string;
};

type SnapshotHub = {
  hubId: number;
  parking: {percent: number | null};
  charging: {percent: number | null};
  availableVehicles: number;
};

type Snapshot = {
  virtualMinute: number;
  hubs: SnapshotHub[];
};

type SimAlert = {
  virtualMinute: number;
  hubId: number;
  category: string;
  status: string;
};

type Version = {
  resourceType: string;
  resourceId: number;
  expectedResourceVersion: number;
  expectedAllocationVersion: number;
};

type Recommendation = {
  id: number;
  code: string;
  type?: string;
  title: string;
  status: string;
  version: number;
  actionPayload: {
    hubCode?: string;
    sourceHubId?: number;
    targetHubId?: number;
    vehicleIds?: number[];
    vehicleCodes?: string[];
    pointId?: number;
    emergencyOverride?: boolean;
    versions: Version[];
  };
};

type Result = {
  runId: number;
  scenarioCode: string;
  source: string;
  status: string;
  baseConfigVersion: number;
  seed: number;
  failureReason?: string | null;
  result: {
    timeline: Snapshot[];
    alerts?: SimAlert[];
  } | null;
  recommendations: Recommendation[];
};

type ScenarioOption = {
  code: 'SCEN-01' | 'DEMAND_SURGE' | 'CHARGER_FAILURE' | 'BATTERY_PRESSURE';
  title: string;
  badge: string;
  badgeClass: string;
  tone: 'green' | 'blue' | 'red' | 'amber';
  description: string;
};

const SCENARIOS: ScenarioOption[] = [
  {
    code: 'SCEN-01',
    title: 'Kịch bản vận hành chuẩn (SCEN-01)',
    badge: 'Kịch bản chuẩn',
    badgeClass: 'badge-success',
    tone: 'green',
    description: 'Mô phỏng trạng thái vận hành cơ sở của toàn mạng lưới theo tham số nhu cầu để đối chiếu khả năng đáp ứng.'
  },
  {
    code: 'DEMAND_SURGE',
    title: 'Đột biến nhu cầu di chuyển',
    badge: 'Nhu cầu cao',
    badgeClass: 'badge-info',
    tone: 'blue',
    description: 'Tăng mạnh tần suất thuê/trả xe theo tỷ lệ % (0–300%) để kiểm tra nguy cơ cạn xe và quá tải ô đỗ.'
  },
  {
    code: 'CHARGER_FAILURE',
    title: 'Sự cố hỏng cổng sạc',
    badge: 'Sự cố hạ tầng',
    badgeClass: 'badge-danger',
    tone: 'red',
    description: 'Mô phỏng một cổng sạc tại Hub mục tiêu đột ngột ngưng hoạt động tại mốc 1/3 thời lượng để đánh giá nguy cơ nghẽn sạc.'
  },
  {
    code: 'BATTERY_PRESSURE',
    title: 'Áp lực pin yếu đồng loạt',
    badge: 'Hàng đợi sạc',
    badgeClass: 'badge-warning',
    tone: 'amber',
    description: 'Hạ mức pin đội xe đầu phiên để kiểm thử sức chịu tải của hàng đợi sạc tại các Hub.'
  }
];

const DURATION_PRESETS = [30, 60, 120] as const;
const OVERLOAD_THRESHOLD = 85;
const WARNING_THRESHOLD = 70;

type SeriesPoint = {
  minute: number;
  parkingPct: number | null;
  chargingPct: number | null;
  availableVehicles: number;
};

type HubSummary = {
  hubId: number;
  code: string;
  name: string;
  peakParking: number | null;
  peakParkingMinute: number;
  peakCharging: number | null;
  peakChargingMinute: number;
  minAvailable: number;
  minAvailableMinute: number;
};

function getPercentTone(pct: number | null): 'success' | 'warning' | 'danger' {
  if (pct === null) return 'success';
  if (pct >= OVERLOAD_THRESHOLD) return 'danger';
  if (pct >= WARNING_THRESHOLD) return 'warning';
  return 'success';
}

function getToneBadgeText(tone: 'success' | 'warning' | 'danger'): string {
  if (tone === 'danger') return 'Quá tải';
  if (tone === 'warning') return 'Cảnh báo';
  return 'An toàn';
}

function getToneBadgeClass(tone: 'success' | 'warning' | 'danger'): string {
  if (tone === 'danger') return 'badge-danger';
  if (tone === 'warning') return 'badge-warning';
  return 'badge-success';
}

function getScenarioTitle(code: string): string {
  return SCENARIOS.find(s => s.code === code)?.title || code;
}

function buildLineAndAreaPaths(
  points: {x: number; y: number | null}[],
  yBottom: number
): {linePath: string; areaPath: string} {
  let linePath = '';
  let areaPath = '';
  let segment: {x: number; y: number}[] = [];

  const flush = () => {
    if (segment.length === 0) return;
    const lineSeg = segment.map((pt, i) => `${i === 0 ? 'M' : 'L'} ${pt.x.toFixed(1)} ${pt.y.toFixed(1)}`).join(' ');
    linePath += (linePath ? ' ' : '') + lineSeg;
    if (segment.length >= 1) {
      const first = segment[0];
      const last = segment[segment.length - 1];
      areaPath +=
        (areaPath ? ' ' : '') +
        `${lineSeg} L ${last.x.toFixed(1)} ${yBottom.toFixed(1)} L ${first.x.toFixed(1)} ${yBottom.toFixed(1)} Z`;
    }
    segment = [];
  };

  for (const p of points) {
    if (p.y === null || Number.isNaN(p.y)) {
      flush();
    } else {
      segment.push({x: p.x, y: p.y});
    }
  }
  flush();
  return {linePath, areaPath};
}

function formatPct(value: number | null): string {
  return value === null ? 'N/A' : `${value.toFixed(1)}%`;
}

function splitRecommendationTitle(title: string): {headline: string; reason: string | null} {
  const match = title.match(/^(.*?)\s*\(([^()]+)\)\s*$/);
  if (match && match[1].trim() && match[2].trim()) {
    return {headline: match[1].trim(), reason: match[2].trim()};
  }
  return {headline: title, reason: null};
}

export function RealSimulation({screen}: {screen: string}) {
  const [hubs, setHubs] = useState<Hub[]>([]);
  const [hub, setHub] = useState('');
  const [duration, setDuration] = useState(60);
  const [arrivals, setArrivals] = useState(60);
  const [seed, setSeed] = useState(12345);
  const [scenarioCode, setScenarioCode] = useState<ScenarioOption['code']>('DEMAND_SURGE');

  const [result, setResult] = useState<Result | null>(null);
  const [runId, setRunId] = useState(() => sessionStorage.getItem('semh:last-simulation') || '');
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(false);

  const [timelineHub, setTimelineHub] = useState('all');
  const [showRawTable, setShowRawTable] = useState(false);
  const [timelinePage, setTimelinePage] = useState(0);

  const [hoverIdxOcc, setHoverIdxOcc] = useState<number | null>(null);
  const [hoverIdxVeh, setHoverIdxVeh] = useState<number | null>(null);

  const [applyingRec, setApplyingRec] = useState<Recommendation | null>(null);

  useEffect(() => {
    api
      .request<{hubs: Hub[]}>('/occ/monitoring/overview')
      .then(x => setHubs(x.hubs))
      .catch(e => setError(e.message));
  }, []);

  useEffect(() => {
    if (screen === 'simulation' || !runId) return;
    const c = new AbortController();
    api
      .request<Result>(`/occ/simulations/runs/${runId}/results`, {signal: c.signal})
      .then(data => {
        setResult(data);
        setTimelineHub('all');
        setTimelinePage(0);
        setShowRawTable(false);
        setHoverIdxOcc(null);
        setHoverIdxVeh(null);
      })
      .catch(e => {
        if (e.name !== 'AbortError') setError(e.message);
      });
    return () => c.abort();
  }, [screen, runId]);

  const hubMap = useMemo(() => {
    const map = new Map<number, Hub>();
    for (const h of hubs) map.set(h.id, h);
    return map;
  }, [hubs]);

  const timeline = useMemo(() => result?.result?.timeline ?? [], [result]);

  const availableHubTabs = useMemo(() => {
    const seen = new Map<number, {id: number; code: string; name: string}>();
    for (const h of hubs) {
      if (!h.status || h.status === 'ACTIVE') {
        seen.set(h.id, {id: h.id, code: h.code, name: h.name});
      }
    }
    for (const snap of timeline) {
      for (const sh of snap.hubs) {
        if (!seen.has(sh.hubId)) {
          const fromMeta = hubMap.get(sh.hubId);
          seen.set(sh.hubId, {
            id: sh.hubId,
            code: fromMeta?.code || `HUB-${sh.hubId}`,
            name: fromMeta?.name || `Hub #${sh.hubId}`
          });
        }
      }
    }
    return Array.from(seen.values()).sort((a, b) => a.code.localeCompare(b.code));
  }, [hubs, hubMap, timeline]);

  const analytics = useMemo(() => {
    let peakParkingVal: number | null = null;
    let peakParkingHubId = 0;
    let peakParkingMinute = 0;

    let peakChargingVal: number | null = null;
    let peakChargingHubId = 0;
    let peakChargingMinute = 0;

    let minAvailVal = Number.POSITIVE_INFINITY;
    let minAvailHubId = 0;
    let minAvailMinute = 0;

    const perHub = new Map<number, HubSummary>();

    for (const tab of availableHubTabs) {
      perHub.set(tab.id, {
        hubId: tab.id,
        code: tab.code,
        name: tab.name,
        peakParking: null,
        peakParkingMinute: 0,
        peakCharging: null,
        peakChargingMinute: 0,
        minAvailable: Number.POSITIVE_INFINITY,
        minAvailableMinute: 0
      });
    }

    const breachKeys = new Set<string>();

    for (const snap of timeline) {
      const m = snap.virtualMinute;
      for (const sh of snap.hubs) {
        let entry = perHub.get(sh.hubId);
        if (!entry) {
          const meta = hubMap.get(sh.hubId);
          entry = {
            hubId: sh.hubId,
            code: meta?.code || `HUB-${sh.hubId}`,
            name: meta?.name || `Hub #${sh.hubId}`,
            peakParking: null,
            peakParkingMinute: 0,
            peakCharging: null,
            peakChargingMinute: 0,
            minAvailable: Number.POSITIVE_INFINITY,
            minAvailableMinute: 0
          };
          perHub.set(sh.hubId, entry);
        }

        const pPct = sh.parking?.percent ?? null;
        if (pPct !== null) {
          if (peakParkingVal === null || pPct > peakParkingVal) {
            peakParkingVal = pPct;
            peakParkingHubId = sh.hubId;
            peakParkingMinute = m;
          }
          if (entry.peakParking === null || pPct > entry.peakParking) {
            entry.peakParking = pPct;
            entry.peakParkingMinute = m;
          }
          if (pPct >= OVERLOAD_THRESHOLD) {
            breachKeys.add(`${sh.hubId}:PARKING`);
          }
        }

        const cPct = sh.charging?.percent ?? null;
        if (cPct !== null) {
          if (peakChargingVal === null || cPct > peakChargingVal) {
            peakChargingVal = cPct;
            peakChargingHubId = sh.hubId;
            peakChargingMinute = m;
          }
          if (entry.peakCharging === null || cPct > entry.peakCharging) {
            entry.peakCharging = cPct;
            entry.peakChargingMinute = m;
          }
          if (cPct >= OVERLOAD_THRESHOLD) {
            breachKeys.add(`${sh.hubId}:CHARGING`);
          }
        }

        if (sh.availableVehicles < minAvailVal) {
          minAvailVal = sh.availableVehicles;
          minAvailHubId = sh.hubId;
          minAvailMinute = m;
        }
        if (sh.availableVehicles < entry.minAvailable) {
          entry.minAvailable = sh.availableVehicles;
          entry.minAvailableMinute = m;
        }
      }
    }

    const hubSummaries = Array.from(perHub.values())
      .map(h => ({
        ...h,
        minAvailable: Number.isFinite(h.minAvailable) ? h.minAvailable : 0
      }))
      .sort((a, b) => a.code.localeCompare(b.code));

    const alertsFromResult = result?.result?.alerts;
    const overloadAlertCount = Array.isArray(alertsFromResult)
      ? alertsFromResult.filter(a => a.status === 'OPEN').length
      : breachKeys.size;

    const hubCode = (id: number) => hubMap.get(id)?.code || (id ? `HUB-${id}` : '—');

    return {
      peakParking: {
        value: peakParkingVal,
        hubCode: hubCode(peakParkingHubId),
        minute: peakParkingMinute
      },
      peakCharging: {
        value: peakChargingVal,
        hubCode: hubCode(peakChargingHubId),
        minute: peakChargingMinute
      },
      minAvailable: {
        value: Number.isFinite(minAvailVal) ? minAvailVal : 0,
        hubCode: hubCode(minAvailHubId),
        minute: minAvailMinute
      },
      overloadAlertCount,
      hubSummaries
    };
  }, [timeline, availableHubTabs, hubMap, result]);

  const series: SeriesPoint[] = useMemo(() => {
    return timeline.map(snap => {
      if (timelineHub === 'all') {
        const parkVals = snap.hubs
          .map(h => h.parking?.percent)
          .filter((v): v is number => v !== null && v !== undefined);
        const chargeVals = snap.hubs
          .map(h => h.charging?.percent)
          .filter((v): v is number => v !== null && v !== undefined);
        const totalAvail = snap.hubs.reduce((sum, h) => sum + (h.availableVehicles || 0), 0);
        return {
          minute: snap.virtualMinute,
          parkingPct: parkVals.length > 0 ? Math.max(...parkVals) : null,
          chargingPct: chargeVals.length > 0 ? Math.max(...chargeVals) : null,
          availableVehicles: totalAvail
        };
      }
      const target = snap.hubs.find(h => String(h.hubId) === timelineHub);
      return {
        minute: snap.virtualMinute,
        parkingPct: target?.parking?.percent ?? null,
        chargingPct: target?.charging?.percent ?? null,
        availableVehicles: target?.availableVehicles ?? 0
      };
    });
  }, [timeline, timelineHub]);

  const maxMinute = series.length > 0 ? series[series.length - 1].minute : 0;
  const faultMinute = result?.scenarioCode === 'CHARGER_FAILURE' && maxMinute > 0 ? Math.floor(maxMinute / 3) : null;

  async function run(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError('');
    setNotice('');
    try {
      const r = await api.request<Result>('/occ/simulations/runs', {
        method: 'POST',
        body: {
          scenarioCode,
          parameters: {
            targetHubId: hub ? Number(hub) : null,
            demandSurgePercent: arrivals
          },
          duration,
          randomSeed: seed
        }
      });
      setResult(r);
      setRunId(String(r.runId));
      sessionStorage.setItem('semh:last-simulation', String(r.runId));
      setNotice(`Đã khởi chạy mô phỏng thành công phiên #${r.runId} (${getScenarioTitle(r.scenarioCode)}).`);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể chạy mô phỏng.');
    } finally {
      setBusy(false);
    }
  }

  async function confirmApply() {
    if (!result || !applyingRec) return;
    setBusy(true);
    setError('');
    setNotice('');
    try {
      const done = await api.request<{code?: string}>(`/occ/simulations/recommendations/${applyingRec.id}/apply`, {
        method: 'POST',
        body: {
          commandId: crypto.randomUUID(),
          expectedRecommendationVersion: applyingRec.version,
          expectedConfigVersion: result.baseConfigVersion,
          versions: applyingRec.actionPayload.versions || []
        }
      });
      setResult(await api.request<Result>(`/occ/simulations/runs/${result.runId}/results`));
      setNotice(done.code ? `Đã áp dụng thành công khuyến nghị: ${done.code} vào vận hành.` : 'Đã áp dụng khuyến nghị thành công.');
      setApplyingRec(null);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể áp dụng khuyến nghị.');
    } finally {
      setBusy(false);
    }
  }

  // SVG Geometry Constants for Chart 1 (Occupancy %)
  const occW = 820;
  const occH = 290;
  const occPad = {top: 26, right: 20, bottom: 34, left: 48};
  const occPlotW = occW - occPad.left - occPad.right;
  const occPlotH = occH - occPad.top - occPad.bottom;

  const occX = (idx: number) =>
    series.length <= 1 ? occPad.left + occPlotW / 2 : occPad.left + (idx / (series.length - 1)) * occPlotW;
  const occY = (pct: number) => occPad.top + ((100 - Math.max(0, Math.min(100, pct))) / 100) * occPlotH;

  const parkingPaths = useMemo(
    () =>
      buildLineAndAreaPaths(
        series.map((p, idx) => ({x: occX(idx), y: p.parkingPct === null ? null : occY(p.parkingPct)})),
        occPad.top + occPlotH
      ),
    [series]
  );

  const chargingPaths = useMemo(
    () =>
      buildLineAndAreaPaths(
        series.map((p, idx) => ({x: occX(idx), y: p.chargingPct === null ? null : occY(p.chargingPct)})),
        occPad.top + occPlotH
      ),
    [series]
  );

  // SVG Geometry Constants for Chart 2 (Available Vehicles)
  const vehW = 540;
  const vehH = 250;
  const vehPad = {top: 24, right: 18, bottom: 34, left: 42};
  const vehPlotW = vehW - vehPad.left - vehPad.right;
  const vehPlotH = vehH - vehPad.top - vehPad.bottom;

  const maxAvailY = useMemo(() => {
    const rawMax = series.reduce((m, p) => Math.max(m, p.availableVehicles), 0);
    if (rawMax <= 4) return 5;
    return Math.ceil(rawMax * 1.15);
  }, [series]);

  const vehX = (idx: number) =>
    series.length <= 1 ? vehPad.left + vehPlotW / 2 : vehPad.left + (idx / (series.length - 1)) * vehPlotW;
  const vehY = (val: number) => vehPad.top + (1 - val / maxAvailY) * vehPlotH;

  const vehiclePaths = useMemo(
    () =>
      buildLineAndAreaPaths(
        series.map((p, idx) => ({x: vehX(idx), y: vehY(p.availableVehicles)})),
        vehPad.top + vehPlotH
      ),
    [series, maxAvailY]
  );

  const zeroVehicleIndices = useMemo(
    () => series.map((p, idx) => (p.availableVehicles === 0 ? idx : -1)).filter(idx => idx >= 0),
    [series]
  );

  const xTickIndices = useMemo(() => {
    if (series.length === 0) return [];
    if (series.length <= 6) return series.map((_, i) => i);
    const steps = 5;
    const indices = new Set<number>();
    for (let i = 0; i <= steps; i++) {
      indices.add(Math.round((i / steps) * (series.length - 1)));
    }
    return Array.from(indices).sort((a, b) => a - b);
  }, [series]);

  const vehYTicks = useMemo(() => {
    const ticks = new Set<number>([0, Math.round(maxAvailY / 2), maxAvailY]);
    return Array.from(ticks).sort((a, b) => a - b);
  }, [maxAvailY]);

  function handleChartHover(
    e: MouseEvent<SVGSVGElement>,
    width: number,
    padLeft: number,
    plotW: number,
    setter: (idx: number | null) => void
  ) {
    if (series.length === 0) return;
    if (series.length === 1) {
      setter(0);
      return;
    }
    const rect = e.currentTarget.getBoundingClientRect();
    if (rect.width <= 0) return;
    const svgX = ((e.clientX - rect.left) / rect.width) * width;
    const ratio = Math.max(0, Math.min(1, (svgX - padLeft) / plotW));
    const idx = Math.round(ratio * (series.length - 1));
    setter(idx);
  }

  const rawRows = useMemo(() => {
    return timeline.flatMap(s =>
      s.hubs
        .filter(h => timelineHub === 'all' || String(h.hubId) === timelineHub)
        .map(h => ({minute: s.virtualMinute, ...h}))
    );
  }, [timeline, timelineHub]);

  const selectedHubLabel =
    timelineHub === 'all'
      ? 'Tất cả Hub (Mức đỉnh chiếm dụng & Tổng xe khả dụng)'
      : (() => {
          const found = availableHubTabs.find(t => String(t.id) === timelineHub);
          return found ? `${found.code} · ${found.name}` : `Hub #${timelineHub}`;
        })();

  function renderRecommendationCard(r: Recommendation) {
    const isRedistribution =
      r.type === 'REDISTRIBUTION' ||
      (r.actionPayload?.sourceHubId !== undefined && r.actionPayload?.targetHubId !== undefined);
    const typeLabel = isRedistribution ? 'Điều phối xe' : 'Ưu tiên sạc';
    const typeClass = isRedistribution ? 'badge-info' : 'badge-warning';

    const sourceCode = r.actionPayload?.sourceHubId ? hubMap.get(r.actionPayload.sourceHubId)?.code || `Hub #${r.actionPayload.sourceHubId}` : null;
    const targetCode = r.actionPayload?.targetHubId ? hubMap.get(r.actionPayload.targetHubId)?.code || `Hub #${r.actionPayload.targetHubId}` : null;
    const vehicleCount = r.actionPayload?.vehicleIds?.length ?? r.actionPayload?.vehicleCodes?.length ?? 0;
    const {headline, reason} = splitRecommendationTitle(r.title);

    return (
      <div className="sim-rec-card" key={r.id}>
        <div className="sim-rec-body">
          <div className="sim-rec-badges">
            <span className={`badge ${typeClass}`}>{typeLabel}</span>
            <span className={`badge ${r.status === 'APPLIED' ? 'badge-success' : 'badge-warning'}`}>
              {r.status === 'APPLIED' ? 'ĐÃ ÁP DỤNG' : 'CHỜ PHÊ DUYỆT'}
            </span>
          </div>
          <div className="sim-rec-title">{headline}</div>
          {reason && (
            <div className="sim-rec-reason">
              <span className="sim-rec-reason-label">Lý do đề xuất:</span>
              <span>{reason}</span>
            </div>
          )}
          <div className="sim-rec-meta">
            <span>
              Mã: <strong>{r.code}</strong>
            </span>
            <span>Phiên bản: v{r.version}</span>
            {sourceCode && targetCode && (
              <span>
                Lộ trình: <strong>{sourceCode} → {targetCode}</strong>
                {vehicleCount > 0 ? ` (${vehicleCount} xe)` : ''}
              </span>
            )}
            {r.actionPayload?.hubCode && (
              <span>
                Trạm: <strong>{r.actionPayload.hubCode}</strong>
              </span>
            )}
            {r.actionPayload?.vehicleCodes && r.actionPayload.vehicleCodes.length > 0 && (
              <span>
                Xe: <strong>{r.actionPayload.vehicleCodes.join(', ')}</strong>
              </span>
            )}
            {!isRedistribution && r.actionPayload?.pointId !== undefined && (
              <span>
                Cổng sạc: <strong>#{r.actionPayload.pointId}</strong>
              </span>
            )}
          </div>
        </div>

        {screen === 'recommendations' && r.status === 'PENDING' && (
          <button
            type="button"
            disabled={busy}
            onClick={() => setApplyingRec(r)}
            className="btn-success"
          >
            Áp dụng vào vận hành
          </button>
        )}
      </div>
    );
  }

  return (
    <section className="card form">
      <div className="sim-header">
        <div>
          <h2>
            {screen === 'simulation'
              ? 'Thử nghiệm Kịch bản Giả định (What-If Simulation)'
              : screen === 'simulation-results'
              ? 'Kết quả Mô phỏng & Dự báo Vận hành'
              : 'Phê duyệt & Áp dụng Khuyến nghị Vận hành'}
          </h2>
          <p className="sim-subtitle">
            Mô hình mô phỏng xác định giúp dự báo quá tải ô đỗ, nghẽn cổng sạc và thiếu hụt xe theo thời gian ảo. Chạy hoàn toàn độc lập, không tác động tới dữ liệu vận hành thực tế cho tới khi bạn xác nhận áp dụng.
          </p>
        </div>
      </div>

      {error && (
        <p className="error" role="alert">
          {error}
        </p>
      )}

      {notice && screen === 'simulation' && result && (
        <div className="sim-success-banner" role="status">
          <div className="sim-success-info">
            <IconCheckCircle size={20} />
            <span>{notice}</span>
          </div>
          <div className="sim-success-actions">
            <Link to="/occ/simulation-results" className="sim-link-btn primary">
              Xem biểu đồ dự báo →
            </Link>
            <Link to="/occ/recommendations" className="sim-link-btn outline">
              Áp dụng khuyến nghị →
            </Link>
          </div>
        </div>
      )}

      {notice && screen !== 'simulation' && (
        <p className="notice" role="status">
          {notice}
        </p>
      )}

      {/* Screen Simulation: Scenario Selection Cards & Parameters */}
      {screen === 'simulation' && (
        <form onSubmit={run}>
          <span className="sim-section-label">1. Chọn kịch bản mô phỏng</span>
          <div className="sim-scenario-grid" role="radiogroup" aria-label="Kịch bản mô phỏng">
            {SCENARIOS.map(sc => {
              const isSelected = scenarioCode === sc.code;
              return (
                <button
                  type="button"
                  key={sc.code}
                  role="radio"
                  aria-checked={isSelected}
                  className={`sim-scenario-card ${isSelected ? 'active' : ''}`}
                  onClick={() => setScenarioCode(sc.code)}
                >
                  <div className="sim-scenario-top">
                    <span className={`sim-scenario-icon tone-${sc.tone}`}>
                      {sc.code === 'SCEN-01' ? (
                        <IconHub size={20} />
                      ) : sc.code === 'DEMAND_SURGE' ? (
                        <IconSimulation size={20} />
                      ) : sc.code === 'CHARGER_FAILURE' ? (
                        <IconPlug size={20} />
                      ) : (
                        <IconBattery size={20} />
                      )}
                    </span>
                    <span className={`badge ${sc.badgeClass}`}>{sc.badge}</span>
                  </div>
                  <div className="sim-scenario-title">{sc.title}</div>
                  <p className="sim-scenario-desc">{sc.description}</p>
                </button>
              );
            })}
          </div>

          <span className="sim-section-label">2. Thiết lập tham số mô phỏng</span>
          <div className="sim-form-grid">
            <div className="sim-field">
              <label htmlFor="sim-target-hub">Trạm Hub mục tiêu</label>
              <select
                id="sim-target-hub"
                value={hub}
                onChange={e => setHub(e.target.value)}
              >
                <option value="">Toàn mạng lưới (Tất cả Hub)</option>
                {hubs.map(h => (
                  <option value={h.id} key={h.id}>
                    {h.code} · {h.name}
                  </option>
                ))}
              </select>
              <p className="sim-field-hint">
                {scenarioCode === 'CHARGER_FAILURE'
                  ? 'Khuyên chọn một Hub cụ thể để cô lập điểm nghẽn khi cổng sạc tại Hub đó gặp sự cố.'
                  : 'Chọn một Hub trọng điểm hoặc để mặc định mô phỏng toàn mạng lưới.'}
              </p>
            </div>

            <div className="sim-field">
              <label htmlFor="sim-duration">Thời lượng mô phỏng (1–240 phút ảo)</label>
              <div className="sim-inline-row">
                <div className="sim-preset-group" aria-label="Chọn nhanh thời lượng">
                  {DURATION_PRESETS.map(p => (
                    <button
                      type="button"
                      key={p}
                      className={`sim-preset-btn ${duration === p ? 'active' : ''}`}
                      onClick={() => setDuration(p)}
                    >
                      {p}p
                    </button>
                  ))}
                </div>
                <input
                  id="sim-duration"
                  type="number"
                  min={1}
                  max={240}
                  step={1}
                  required
                  value={duration}
                  onChange={e => setDuration(Math.max(1, Math.min(240, Number(e.target.value) || 1)))}
                />
              </div>
              <p className="sim-field-hint">
                Thời lượng càng dài giúp quan sát rõ chu kỳ đầy trạm và quá trình hồi phục hàng đợi.
              </p>
            </div>

            <div className="sim-field">
              <label htmlFor="sim-surge-num">
                Tỷ lệ đột biến nhu cầu: <strong>+{arrivals}%</strong>
              </label>
              <div className="sim-range-row">
                <input
                  aria-label="Thanh trượt tỷ lệ đột biến nhu cầu"
                  type="range"
                  min={0}
                  max={300}
                  step={5}
                  value={arrivals}
                  onChange={e => setArrivals(Number(e.target.value))}
                />
                <input
                  id="sim-surge-num"
                  className="sim-range-num"
                  type="number"
                  min={0}
                  max={300}
                  required
                  value={arrivals}
                  onChange={e => setArrivals(Math.max(0, Math.min(300, Number(e.target.value) || 0)))}
                />
              </div>
              <p className="sim-field-hint">
                0% là nhu cầu cơ sở; 100%–300% tăng mạnh áp lực thuê và trả xe tại trạm.
              </p>
            </div>

            <div className="sim-field">
              <label htmlFor="sim-seed">Hạt giống ngẫu nhiên (Random Seed)</label>
              <div className="sim-inline-row">
                <input
                  id="sim-seed"
                  type="number"
                  required
                  value={seed}
                  onChange={e => setSeed(Number(e.target.value))}
                />
                <button
                  type="button"
                  className="secondary"
                  style={{flexShrink: 0}}
                  onClick={() => setSeed(Math.floor(10000 + Math.random() * 90000))}
                >
                  <IconRefresh size={14} /> Ngẫu nhiên
                </button>
              </div>
              <p className="sim-field-hint">
                Giữ nguyên Seed để tái hiện chính xác cùng một chuỗi biến động khi đối chiếu phương án.
              </p>
            </div>
          </div>

          <button type="submit" disabled={busy}>
            <IconSimulation size={16} /> {busy ? 'Đang giải bài toán mô phỏng...' : 'Khởi chạy mô phỏng What-If'}
          </button>
        </form>
      )}

      {/* Empty State on Simulation Results & Recommendations */}
      {screen !== 'simulation' && !result && (
        <div className="sim-empty-notice">
          <p>Chưa có kết quả mô phỏng nào trong phiên làm việc này.</p>
          <span style={{fontSize: '13px', color: '#78350f'}}>
            Vui lòng chuyển sang mục{' '}
            <Link to="/occ/simulation" style={{color: '#2563eb', fontWeight: 700}}>
              Kịch bản giả định
            </Link>{' '}
            để thiết lập thông số và chạy mô phỏng.
          </span>
        </div>
      )}

      {/* Results on Simulation Results & Recommendations */}
      {screen !== 'simulation' && result && (
        <>
          <div className="sim-run-bar">
            <div>
              <strong style={{fontSize: '16px', color: '#0f172a'}}>
                Phiên mô phỏng #{result.runId} — {getScenarioTitle(result.scenarioCode)}
              </strong>
              <div className="sim-run-meta">
                <span>
                  Mã kịch bản: <strong>{result.scenarioCode}</strong>
                </span>
                <span>
                  Nguồn: <strong>{result.source === 'WHAT_IF' ? 'Mô phỏng What-If' : result.source}</strong>
                </span>
                <span>
                  Hạt giống toán học: <strong>{result.seed}</strong>
                </span>
                <span>
                  Cấu hình gốc: <strong>v{result.baseConfigVersion}</strong>
                </span>
              </div>
            </div>
            <div className="sim-run-actions">
              <span
                data-status={result.status}
                className={`badge ${result.status === 'COMPLETED' ? 'badge-success' : 'badge-danger'}`}
              >
                {formatSimulationStatus(result.status)}
              </span>
              {screen === 'simulation-results' && (
                <Link to="/occ/recommendations" className="sim-link-btn primary">
                  Áp dụng khuyến nghị →
                </Link>
              )}
              {screen === 'recommendations' && (
                <Link to="/occ/simulation-results" className="sim-link-btn outline">
                  ← Xem biểu đồ dự báo
                </Link>
              )}
            </div>
          </div>

          {screen === 'simulation-results' && timeline.length === 0 && (
            <div className="warning-alert">
              {result.failureReason || 'Không có dữ liệu dòng thời gian cho phiên mô phỏng này.'}
            </div>
          )}

          {screen === 'simulation-results' && timeline.length > 0 && (
            <>
              {/* Executive KPI Strip */}
              <div className="sim-kpi-grid">
                {(() => {
                  const pTone = getPercentTone(analytics.peakParking.value);
                  return (
                    <div className={`sim-kpi-card tone-${pTone}`}>
                      <div className="sim-kpi-top">
                        <span className="sim-kpi-label">Đỉnh chiếm dụng ô đỗ</span>
                        <span className={`badge ${getToneBadgeClass(pTone)}`}>{getToneBadgeText(pTone)}</span>
                      </div>
                      <div className="sim-kpi-value">{formatPct(analytics.peakParking.value)}</div>
                      <div className="sim-kpi-sub">
                        <IconHub size={14} />
                        <span>
                          Tại <strong>{analytics.peakParking.hubCode}</strong> · phút +{analytics.peakParking.minute}m
                        </span>
                      </div>
                    </div>
                  );
                })()}

                {(() => {
                  const cTone = getPercentTone(analytics.peakCharging.value);
                  return (
                    <div className={`sim-kpi-card tone-${cTone}`}>
                      <div className="sim-kpi-top">
                        <span className="sim-kpi-label">Đỉnh chiếm dụng cổng sạc</span>
                        <span className={`badge ${getToneBadgeClass(cTone)}`}>{getToneBadgeText(cTone)}</span>
                      </div>
                      <div className="sim-kpi-value">{formatPct(analytics.peakCharging.value)}</div>
                      <div className="sim-kpi-sub">
                        <IconPlug size={14} />
                        <span>
                          Tại <strong>{analytics.peakCharging.hubCode}</strong> · phút +{analytics.peakCharging.minute}m
                        </span>
                      </div>
                    </div>
                  );
                })()}

                {(() => {
                  const vVal = analytics.minAvailable.value;
                  const vTone = vVal === 0 ? 'danger' : vVal <= 1 ? 'warning' : 'success';
                  return (
                    <div className={`sim-kpi-card tone-${vTone}`}>
                      <div className="sim-kpi-top">
                        <span className="sim-kpi-label">Xe khả dụng thấp nhất</span>
                        <span className={`badge ${getToneBadgeClass(vTone)}`}>
                          {vVal === 0 ? 'Cạn xe' : vVal <= 1 ? 'Sắp cạn' : 'Đủ xe'}
                        </span>
                      </div>
                      <div className="sim-kpi-value">{vVal} xe</div>
                      <div className="sim-kpi-sub">
                        {vVal === 0 && <IconAlertTriangle size={14} />}
                        <span>
                          Tại <strong>{analytics.minAvailable.hubCode}</strong> · phút +{analytics.minAvailable.minute}m
                        </span>
                      </div>
                    </div>
                  );
                })()}

                {(() => {
                  const alertTone = analytics.overloadAlertCount > 0 ? 'warning' : 'success';
                  return (
                    <div className={`sim-kpi-card tone-${alertTone}`}>
                      <div className="sim-kpi-top">
                        <span className="sim-kpi-label">Cảnh báo ảo & Khuyến nghị</span>
                        <span className={`badge ${analytics.overloadAlertCount > 0 ? 'badge-warning' : 'badge-success'}`}>
                          {analytics.overloadAlertCount > 0 ? 'Cần lưu ý' : 'Ổn định'}
                        </span>
                      </div>
                      <div className="sim-kpi-value">
                        {analytics.overloadAlertCount} / {result.recommendations.length}
                      </div>
                      <div className="sim-kpi-sub">
                        <span>
                          <strong>{analytics.overloadAlertCount}</strong> cảnh báo quá tải ·{' '}
                          <strong>{result.recommendations.length}</strong> khuyến nghị hành động
                        </span>
                      </div>
                    </div>
                  );
                })()}
              </div>

              {/* Quick Hub Filter Pill Bar */}
              <div className="sim-filter-bar">
                <span className="sim-filter-label">
                  <IconFilter size={15} /> Phạm vi hiển thị biểu đồ:
                </span>
                <div className="sim-pill-list" role="tablist" aria-label="Lọc theo Hub">
                  <button
                    type="button"
                    role="tab"
                    aria-selected={timelineHub === 'all'}
                    className={`sim-pill-btn ${timelineHub === 'all' ? 'active' : ''}`}
                    onClick={() => {
                      setTimelineHub('all');
                      setTimelinePage(0);
                    }}
                  >
                    Tất cả Hub (Mức đỉnh)
                  </button>
                  {availableHubTabs.map(h => (
                    <button
                      type="button"
                      key={h.id}
                      role="tab"
                      aria-selected={timelineHub === String(h.id)}
                      className={`sim-pill-btn ${timelineHub === String(h.id) ? 'active' : ''}`}
                      onClick={() => {
                        setTimelineHub(String(h.id));
                        setTimelinePage(0);
                      }}
                    >
                      {h.code}
                    </button>
                  ))}
                </div>
              </div>

              {/* Chart 1: Main Interactive SVG Occupancy Chart */}
              <div className="sim-chart-panel">
                <div className="sim-chart-head">
                  <div>
                    <h3 className="sim-chart-title">
                      Diễn biến chiếm dụng Ô đỗ &amp; Cổng sạc theo thời gian ảo (0 → +{maxMinute}m)
                    </h3>
                    <p className="sim-chart-subtitle">
                      Đang xem: <strong>{selectedHubLabel}</strong> · Di chuột lên biểu đồ để xem chi tiết từng phút.
                    </p>
                  </div>
                  <div className="sim-legend">
                    <span className="sim-legend-item">
                      <span className="sim-swatch" style={{background: '#2563eb'}} /> Ô đỗ (%)
                    </span>
                    <span className="sim-legend-item">
                      <span className="sim-swatch" style={{background: '#f59e0b'}} /> Cổng sạc (%)
                    </span>
                    <span className="sim-legend-item">
                      <span className="sim-swatch dashed" /> Ngưỡng quá tải 85%
                    </span>
                    {faultMinute !== null && (
                      <span className="sim-legend-item" style={{color: '#b91c1c'}}>
                        <span className="sim-swatch dot" style={{background: '#dc2626'}} /> Sự cố cổng sạc (+{faultMinute}m)
                      </span>
                    )}
                  </div>
                </div>

                <div className="sim-svg-wrap">
                  <svg
                    viewBox={`0 0 ${occW} ${occH}`}
                    className="sim-svg"
                    role="img"
                    aria-label="Biểu đồ diễn biến chiếm dụng ô đỗ và cổng sạc"
                    onMouseMove={e => handleChartHover(e, occW, occPad.left, occPlotW, setHoverIdxOcc)}
                    onMouseLeave={() => setHoverIdxOcc(null)}
                  >
                    <defs>
                      <linearGradient id="simGradParking" x1="0" y1="0" x2="0" y2="1">
                        <stop offset="0%" stopColor="#2563eb" stopOpacity="0.22" />
                        <stop offset="100%" stopColor="#2563eb" stopOpacity="0.02" />
                      </linearGradient>
                      <linearGradient id="simGradCharging" x1="0" y1="0" x2="0" y2="1">
                        <stop offset="0%" stopColor="#f59e0b" stopOpacity="0.20" />
                        <stop offset="100%" stopColor="#f59e0b" stopOpacity="0.02" />
                      </linearGradient>
                    </defs>

                    {/* Danger zone above 85% */}
                    <rect
                      x={occPad.left}
                      y={occPad.top}
                      width={occPlotW}
                      height={occY(OVERLOAD_THRESHOLD) - occPad.top}
                      fill="rgba(220, 38, 38, 0.07)"
                    />

                    {/* Horizontal Gridlines & Y Labels */}
                    {[0, 25, 50, 75, 100].map(val => {
                      const y = occY(val);
                      return (
                        <g key={val}>
                          <line
                            x1={occPad.left}
                            y1={y}
                            x2={occW - occPad.right}
                            y2={y}
                            stroke="#e2e8f0"
                            strokeWidth="1"
                          />
                          <text
                            x={occPad.left - 8}
                            y={y + 4}
                            textAnchor="end"
                            fontSize="11"
                            fill="#64748b"
                            fontWeight="600"
                          >
                            {val}%
                          </text>
                        </g>
                      );
                    })}

                    {/* 85% Threshold Dashed Line */}
                    <line
                      x1={occPad.left}
                      y1={occY(OVERLOAD_THRESHOLD)}
                      x2={occW - occPad.right}
                      y2={occY(OVERLOAD_THRESHOLD)}
                      stroke="#dc2626"
                      strokeWidth="1.75"
                      strokeDasharray="6 4"
                    />
                    <text
                      x={occW - occPad.right - 4}
                      y={occY(OVERLOAD_THRESHOLD) - 5}
                      textAnchor="end"
                      fontSize="11"
                      fontWeight="700"
                      fill="#dc2626"
                    >
                      Ngưỡng 85%
                    </text>

                    {/* Charger Failure Marker */}
                    {faultMinute !== null && (
                      (() => {
                        const fx =
                          maxMinute > 0
                            ? occPad.left + (faultMinute / maxMinute) * occPlotW
                            : occPad.left;
                        return (
                          <g>
                            <line
                              x1={fx}
                              y1={occPad.top}
                              x2={fx}
                              y2={occPad.top + occPlotH}
                              stroke="#dc2626"
                              strokeWidth="1.5"
                              strokeDasharray="4 4"
                            />
                            <rect
                              x={Math.min(occW - occPad.right - 118, Math.max(occPad.left + 4, fx - 54))}
                              y={occPad.top + 4}
                              width="112"
                              height="19"
                              rx="4"
                              fill="#fee2e2"
                              stroke="#fecaca"
                            />
                            <text
                              x={Math.min(occW - occPad.right - 62, Math.max(occPad.left + 60, fx + 2))}
                              y={occPad.top + 17}
                              textAnchor="middle"
                              fontSize="10.5"
                              fontWeight="700"
                              fill="#b91c1c"
                            >
                              Sự cố cổng sạc
                            </text>
                          </g>
                        );
                      })()
                    )}

                    {/* Area fills */}
                    {parkingPaths.areaPath && <path d={parkingPaths.areaPath} fill="url(#simGradParking)" />}
                    {chargingPaths.areaPath && <path d={chargingPaths.areaPath} fill="url(#simGradCharging)" />}

                    {/* Lines */}
                    {parkingPaths.linePath && (
                      <path
                        d={parkingPaths.linePath}
                        fill="none"
                        stroke="#2563eb"
                        strokeWidth="2.5"
                        strokeLinejoin="round"
                        strokeLinecap="round"
                      />
                    )}
                    {chargingPaths.linePath && (
                      <path
                        d={chargingPaths.linePath}
                        fill="none"
                        stroke="#f59e0b"
                        strokeWidth="2.5"
                        strokeLinejoin="round"
                        strokeLinecap="round"
                      />
                    )}

                    {/* X Axis Ticks */}
                    {xTickIndices.map(idx => {
                      const x = occX(idx);
                      return (
                        <text
                          key={idx}
                          x={x}
                          y={occH - 10}
                          textAnchor="middle"
                          fontSize="11"
                          fill="#64748b"
                          fontWeight="600"
                        >
                          +{series[idx].minute}m
                        </text>
                      );
                    })}

                    {/* Hover Crosshair */}
                    {hoverIdxOcc !== null && series[hoverIdxOcc] && (
                      <g>
                        <line
                          x1={occX(hoverIdxOcc)}
                          y1={occPad.top}
                          x2={occX(hoverIdxOcc)}
                          y2={occPad.top + occPlotH}
                          stroke="#334155"
                          strokeWidth="1.25"
                          strokeDasharray="3 3"
                        />
                        {series[hoverIdxOcc].parkingPct !== null && (
                          <circle
                            cx={occX(hoverIdxOcc)}
                            cy={occY(series[hoverIdxOcc].parkingPct!)}
                            r="5"
                            fill="#2563eb"
                            stroke="#ffffff"
                            strokeWidth="2"
                          />
                        )}
                        {series[hoverIdxOcc].chargingPct !== null && (
                          <circle
                            cx={occX(hoverIdxOcc)}
                            cy={occY(series[hoverIdxOcc].chargingPct!)}
                            r="5"
                            fill="#f59e0b"
                            stroke="#ffffff"
                            strokeWidth="2"
                          />
                        )}
                      </g>
                    )}
                  </svg>

                  {hoverIdxOcc !== null && series[hoverIdxOcc] && (
                    <div
                      className="sim-tooltip"
                      style={{
                        left: `${(occX(hoverIdxOcc) / occW) * 100}%`,
                        transform: hoverIdxOcc > series.length * 0.65 ? 'translateX(-106%)' : 'translateX(12px)'
                      }}
                    >
                      <div className="sim-tooltip-head">Phút ảo +{series[hoverIdxOcc].minute}m</div>
                      <div className="sim-tooltip-row">
                        <span className="sim-tooltip-dot">
                          <i style={{background: '#3b82f6'}} /> Ô đỗ:
                        </span>
                        <strong>{formatPct(series[hoverIdxOcc].parkingPct)}</strong>
                      </div>
                      <div className="sim-tooltip-row">
                        <span className="sim-tooltip-dot">
                          <i style={{background: '#fbbf24'}} /> Cổng sạc:
                        </span>
                        <strong>{formatPct(series[hoverIdxOcc].chargingPct)}</strong>
                      </div>
                      <div className="sim-tooltip-row">
                        <span className="sim-tooltip-dot">
                          <i style={{background: '#10b981'}} /> Xe khả dụng:
                        </span>
                        <strong>{series[hoverIdxOcc].availableVehicles} xe</strong>
                      </div>
                    </div>
                  )}
                </div>
              </div>

              {/* Charts 2 & 3 Side-by-Side */}
              <div className="sim-charts-two-col">
                {/* Chart 2: Available Vehicles Area Chart */}
                <div className="sim-chart-panel">
                  <div className="sim-chart-head">
                    <div>
                      <h3 className="sim-chart-title">Biến động số xe khả dụng tại trạm</h3>
                      <p className="sim-chart-subtitle">
                        {timelineHub === 'all' ? 'Tổng số xe khả dụng trên toàn mạng lưới' : `Số xe khả dụng tại ${selectedHubLabel.split(' · ')[0]}`}
                      </p>
                    </div>
                    <div className="sim-legend">
                      <span className="sim-legend-item">
                        <span className="sim-swatch" style={{background: '#10b981'}} /> Xe khả dụng
                      </span>
                      {zeroVehicleIndices.length > 0 && (
                        <span className="sim-legend-item" style={{color: '#b91c1c'}}>
                          <span className="sim-swatch dot" style={{background: '#dc2626'}} /> Cạn xe (0 xe)
                        </span>
                      )}
                    </div>
                  </div>

                  <div className="sim-svg-wrap">
                    <svg
                      viewBox={`0 0 ${vehW} ${vehH}`}
                      className="sim-svg"
                      role="img"
                      aria-label="Biểu đồ biến động số xe khả dụng tại trạm"
                      onMouseMove={e => handleChartHover(e, vehW, vehPad.left, vehPlotW, setHoverIdxVeh)}
                      onMouseLeave={() => setHoverIdxVeh(null)}
                    >
                      <defs>
                        <linearGradient id="simGradVehicles" x1="0" y1="0" x2="0" y2="1">
                          <stop offset="0%" stopColor="#10b981" stopOpacity="0.26" />
                          <stop offset="100%" stopColor="#10b981" stopOpacity="0.03" />
                        </linearGradient>
                      </defs>

                      {vehYTicks.map(val => {
                        const y = vehY(val);
                        return (
                          <g key={val}>
                            <line
                              x1={vehPad.left}
                              y1={y}
                              x2={vehW - vehPad.right}
                              y2={y}
                              stroke="#e2e8f0"
                              strokeWidth="1"
                            />
                            <text
                              x={vehPad.left - 8}
                              y={y + 4}
                              textAnchor="end"
                              fontSize="11"
                              fill="#64748b"
                              fontWeight="600"
                            >
                              {val}
                            </text>
                          </g>
                        );
                      })}

                      {faultMinute !== null && (
                        (() => {
                          const fx =
                            maxMinute > 0
                              ? vehPad.left + (faultMinute / maxMinute) * vehPlotW
                              : vehPad.left;
                          return (
                            <line
                              x1={fx}
                              y1={vehPad.top}
                              x2={fx}
                              y2={vehPad.top + vehPlotH}
                              stroke="#dc2626"
                              strokeWidth="1.25"
                              strokeDasharray="4 4"
                            />
                          );
                        })()
                      )}

                      {vehiclePaths.areaPath && <path d={vehiclePaths.areaPath} fill="url(#simGradVehicles)" />}
                      {vehiclePaths.linePath && (
                        <path
                          d={vehiclePaths.linePath}
                          fill="none"
                          stroke="#10b981"
                          strokeWidth="2.5"
                          strokeLinejoin="round"
                          strokeLinecap="round"
                        />
                      )}

                      {/* Highlight zero available vehicles */}
                      {zeroVehicleIndices.map(idx => (
                        <circle
                          key={idx}
                          cx={vehX(idx)}
                          cy={vehY(0)}
                          r="4.2"
                          fill="#dc2626"
                          stroke="#ffffff"
                          strokeWidth="1.5"
                        />
                      ))}

                      {xTickIndices.map(idx => (
                        <text
                          key={idx}
                          x={vehX(idx)}
                          y={vehH - 10}
                          textAnchor="middle"
                          fontSize="11"
                          fill="#64748b"
                          fontWeight="600"
                        >
                          +{series[idx].minute}m
                        </text>
                      ))}

                      {hoverIdxVeh !== null && series[hoverIdxVeh] && (
                        <g>
                          <line
                            x1={vehX(hoverIdxVeh)}
                            y1={vehPad.top}
                            x2={vehX(hoverIdxVeh)}
                            y2={vehPad.top + vehPlotH}
                            stroke="#334155"
                            strokeWidth="1.25"
                            strokeDasharray="3 3"
                          />
                          <circle
                            cx={vehX(hoverIdxVeh)}
                            cy={vehY(series[hoverIdxVeh].availableVehicles)}
                            r="5"
                            fill={series[hoverIdxVeh].availableVehicles === 0 ? '#dc2626' : '#10b981'}
                            stroke="#ffffff"
                            strokeWidth="2"
                          />
                        </g>
                      )}
                    </svg>

                    {hoverIdxVeh !== null && series[hoverIdxVeh] && (
                      <div
                        className="sim-tooltip"
                        style={{
                          left: `${(vehX(hoverIdxVeh) / vehW) * 100}%`,
                          transform: hoverIdxVeh > series.length * 0.6 ? 'translateX(-106%)' : 'translateX(12px)'
                        }}
                      >
                        <div className="sim-tooltip-head">Phút ảo +{series[hoverIdxVeh].minute}m</div>
                        <div className="sim-tooltip-row">
                          <span className="sim-tooltip-dot">
                            <i style={{background: series[hoverIdxVeh].availableVehicles === 0 ? '#ef4444' : '#10b981'}} />{' '}
                            Xe khả dụng:
                          </span>
                          <strong>{series[hoverIdxVeh].availableVehicles} xe</strong>
                        </div>
                        <div className="sim-tooltip-row">
                          <span className="sim-tooltip-dot">
                            <i style={{background: '#3b82f6'}} /> Ô đỗ:
                          </span>
                          <strong>{formatPct(series[hoverIdxVeh].parkingPct)}</strong>
                        </div>
                        <div className="sim-tooltip-row">
                          <span className="sim-tooltip-dot">
                            <i style={{background: '#fbbf24'}} /> Cổng sạc:
                          </span>
                          <strong>{formatPct(series[hoverIdxVeh].chargingPct)}</strong>
                        </div>
                      </div>
                    )}
                  </div>
                </div>

                {/* Chart 3: Hub Peak Comparison Horizontal Bar Chart */}
                <div className="sim-chart-panel">
                  <div className="sim-chart-head">
                    <div>
                      <h3 className="sim-chart-title">So sánh mức đỉnh giữa các Hub</h3>
                      <p className="sim-chart-subtitle">Nhấn vào một Hub để lọc nhanh biểu đồ theo trạm đó.</p>
                    </div>
                  </div>

                  <div className="sim-hub-bars">
                    {analytics.hubSummaries.map(hs => {
                      const pTone = getPercentTone(hs.peakParking);
                      const cTone = getPercentTone(hs.peakCharging);
                      const overallTone: 'success' | 'warning' | 'danger' =
                        pTone === 'danger' || cTone === 'danger' || hs.minAvailable === 0
                          ? 'danger'
                          : pTone === 'warning' || cTone === 'warning'
                          ? 'warning'
                          : 'success';
                      const isSelected = timelineHub === String(hs.hubId);

                      return (
                        <button
                          type="button"
                          key={hs.hubId}
                          className={`sim-hub-bar-card ${isSelected ? 'active' : ''}`}
                          onClick={() => {
                            setTimelineHub(isSelected ? 'all' : String(hs.hubId));
                            setTimelinePage(0);
                          }}
                        >
                          <div className="sim-hub-bar-head">
                            <span className="sim-hub-bar-title">
                              <IconHub size={15} /> {hs.code}
                            </span>
                            <div style={{display: 'flex', alignItems: 'center', gap: '6px'}}>
                              <span
                                className={`badge ${
                                  hs.minAvailable === 0 ? 'badge-danger' : hs.minAvailable <= 1 ? 'badge-warning' : 'badge-neutral'
                                }`}
                              >
                                Tối thiểu {hs.minAvailable} xe
                              </span>
                              <span className={`badge ${getToneBadgeClass(overallTone)}`}>
                                {getToneBadgeText(overallTone)}
                              </span>
                            </div>
                          </div>

                          <div className="sim-hub-metrics">
                            <div className="sim-bar-row">
                              <span className="sim-bar-label">Đỉnh ô đỗ</span>
                              <div className="sim-bar-track">
                                <div
                                  className={`sim-bar-fill tone-${pTone}`}
                                  style={{width: `${Math.min(100, hs.peakParking ?? 0)}%`}}
                                />
                              </div>
                              <span className="sim-bar-val">
                                {formatPct(hs.peakParking)}
                              </span>
                            </div>

                            <div className="sim-bar-row">
                              <span className="sim-bar-label">Đỉnh cổng sạc</span>
                              <div className="sim-bar-track">
                                <div
                                  className={`sim-bar-fill tone-${cTone}`}
                                  style={{width: `${Math.min(100, hs.peakCharging ?? 0)}%`}}
                                />
                              </div>
                              <span className="sim-bar-val">
                                {formatPct(hs.peakCharging)}
                              </span>
                            </div>
                          </div>
                        </button>
                      );
                    })}
                  </div>
                </div>
              </div>

              {/* Collapsible Raw Timeline Table */}
              <div className="sim-raw-toggle-wrap">
                <button
                  type="button"
                  className="secondary"
                  aria-expanded={showRawTable}
                  onClick={() => setShowRawTable(prev => !prev)}
                >
                  <IconClock size={15} />{' '}
                  {showRawTable
                    ? 'Ẩn bảng số liệu chi tiết theo từng phút'
                    : 'Xem bảng số liệu chi tiết theo từng phút'}
                </button>

                {showRawTable && (
                  <div style={{marginTop: '12px'}}>
                    <div className="scroll">
                      <table>
                        <thead>
                          <tr>
                            <th>Phút ảo</th>
                            <th>Trạm Hub</th>
                            <th>Tỷ lệ ô đỗ chiếm dụng</th>
                            <th>Tỷ lệ cổng sạc chiếm dụng</th>
                            <th>Xe khả dụng tại trạm</th>
                          </tr>
                        </thead>
                        <tbody>
                          {rawRows.slice(timelinePage * 30, (timelinePage + 1) * 30).map((h, idx) => (
                            <tr key={`${h.minute}-${h.hubId}-${idx}`}>
                              <td>
                                <strong>+{h.minute}m</strong>
                              </td>
                              <td>{hubMap.get(h.hubId)?.code || `Hub #${h.hubId}`}</td>
                              <td>
                                <span
                                  style={{
                                    fontWeight: 700,
                                    color:
                                      h.parking.percent !== null && h.parking.percent >= OVERLOAD_THRESHOLD
                                        ? '#b91c1c'
                                        : '#334155'
                                  }}
                                >
                                  {h.parking.percent === null ? 'N/A' : `${Number(h.parking.percent).toFixed(1)}%`}
                                </span>
                              </td>
                              <td>
                                <span
                                  style={{
                                    fontWeight: 700,
                                    color:
                                      h.charging.percent !== null && h.charging.percent >= OVERLOAD_THRESHOLD
                                        ? '#b91c1c'
                                        : '#334155'
                                  }}
                                >
                                  {h.charging.percent === null ? 'N/A' : `${Number(h.charging.percent).toFixed(1)}%`}
                                </span>
                              </td>
                              <td>
                                <strong>{h.availableVehicles}</strong> xe
                              </td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>

                    <div className="sim-pagination">
                      <span>
                        Trang {timelinePage + 1} / {Math.max(1, Math.ceil(rawRows.length / 30))} ({rawRows.length} dòng)
                      </span>
                      <div className="sim-pagination-buttons">
                        <button
                          type="button"
                          className="secondary"
                          disabled={timelinePage === 0}
                          onClick={() => setTimelinePage(x => x - 1)}
                        >
                          Trang trước
                        </button>
                        <button
                          type="button"
                          className="secondary"
                          disabled={rawRows.length <= (timelinePage + 1) * 30}
                          onClick={() => setTimelinePage(x => x + 1)}
                        >
                          Trang sau
                        </button>
                      </div>
                    </div>
                  </div>
                )}
              </div>
            </>
          )}

          {/* Recommendations Section (O07 & O08) */}
          <h3 style={{marginTop: '24px', fontSize: '16px', display: 'flex', alignItems: 'center', gap: '8px'}}>
            <IconCheckCircle size={18} /> Danh sách Khuyến nghị Hành động ({result.recommendations.length})
          </h3>
          {result.recommendations.length === 0 ? (
            result.status === 'COMPLETED' ? (
              <div className="sim-healthy-card" role="status">
                <div className="sim-healthy-icon">
                  <IconCheckCircle size={22} />
                </div>
                <div className="sim-healthy-content">
                  <strong className="sim-healthy-title">
                    Hạ tầng đáp ứng tốt kịch bản này — không cần can thiệp điều phối
                  </strong>
                  <p className="sim-healthy-sub">
                    Trong suốt thời lượng mô phỏng, không phát hiện điểm nghẽn nghiêm trọng nào đòi hỏi chuyển xe hay can thiệp hàng đợi sạc ngay lập tức.
                  </p>
                </div>
              </div>
            ) : (
              <p style={{color: '#64748b', fontStyle: 'italic', marginTop: '8px'}}>
                Không có khuyến nghị nào phát sinh cho kịch bản này.
              </p>
            )
          ) : (
            <div className="sim-rec-list">{result.recommendations.map(renderRecommendationCard)}</div>
          )}
        </>
      )}

      {/* Confirmation Modal for Safe Recommendation Application (O08) */}
      {applyingRec && (
        <div className="overlay">
          <div className="dialog">
            <div className="dialoghead">
              <h2>Xác nhận Áp dụng Khuyến nghị vào Vận hành</h2>
            </div>
            <p style={{color: '#334155'}}>
              Bạn đang chuẩn bị phê duyệt và thi hành khuyến nghị từ mô phỏng vào dữ liệu vận hành trực tiếp của mạng lưới Hub:
            </p>

            <div
              style={{
                background: '#f8fafc',
                border: '1px solid #cbd5e1',
                borderRadius: '8px',
                padding: '14px',
                fontSize: '13px',
                marginBottom: '16px'
              }}
            >
              <div>
                <strong>Mã khuyến nghị:</strong> {applyingRec.code}
              </div>
              {(() => {
                const {headline, reason} = splitRecommendationTitle(applyingRec.title);
                return (
                  <>
                    <div style={{marginTop: '4px'}}>
                      <strong>Tiêu đề:</strong> {headline}
                    </div>
                    {reason && (
                      <div style={{marginTop: '4px'}}>
                        <strong>Lý do đề xuất:</strong> {reason}
                      </div>
                    )}
                  </>
                );
              })()}
              <div style={{marginTop: '4px'}}>
                <strong>Khóa lạc quan:</strong> {applyingRec.actionPayload?.versions?.length || 0} tài nguyên được bảo vệ tính nhất quán.
              </div>
            </div>

            <div
              style={{
                background: '#fffbeb',
                border: '1px solid #fde68a',
                borderRadius: '8px',
                padding: '12px 14px',
                fontSize: '12.5px',
                color: '#92400e',
                display: 'flex',
                alignItems: 'center',
                gap: '8px'
              }}
            >
              <IconAlertTriangle size={18} />
              <span>
                Thao tác này sẽ cập nhật trạng thái ô đỗ, xe và lịch sạc tương ứng. Đảm bảo bạn đã đối soát trước khi xác nhận.
              </span>
            </div>

            <div className="actions">
              <button
                type="button"
                className="secondary"
                disabled={busy}
                onClick={() => setApplyingRec(null)}
              >
                Hủy bỏ
              </button>
              <button
                type="button"
                className="btn-success"
                disabled={busy}
                onClick={confirmApply}
              >
                {busy ? 'Đang áp dụng...' : 'Xác nhận áp dụng'}
              </button>
            </div>
          </div>
        </div>
      )}
    </section>
  );
}
