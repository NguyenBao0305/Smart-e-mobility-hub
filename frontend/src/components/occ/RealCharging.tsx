import {
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  type DragEvent,
  type FormEvent
} from 'react';
import { Link } from 'react-router-dom';
import { ApiClient } from '../../api/client';
import {
  formatChargingPointStatus,
  formatChargingSessionStatus
} from '../../utils/statusLabels';
import {
  IconAlertTriangle,
  IconArrowRight,
  IconBattery,
  IconCar,
  IconCharging,
  IconCheck,
  IconClock,
  IconHub,
  IconPlug,
  IconRefresh
} from '../common/Icons';

const api = new ApiClient();

type Session = {
  id: number;
  sessionId: number;
  hubId: number;
  hubName?: string;
  vehicleId: number;
  vehicleModel?: string;
  chargingPointId: number | null;
  code: string;
  vehicleCode: string;
  hubCode: string;
  pointCode: string | null;
  status: string;
  batteryAtRequest: number | null;
  currentBatteryLevel?: number | null;
  requestSource?: string;
  priorityScore: number;
  emergencyOverride?: boolean;
  manualOverrideRank: number | null;
  overrideReason?: string | null;
  cableConnected: boolean;
  currentPowerKw?: number | null;
  version: number;
  scheduledStartTime: string | null;
  scheduledEndTime: string | null;
};

type ActiveTrip = {
  id: number;
  code: string;
  status: string;
  vehicleId: number;
  vehicleCode: string;
  batteryLevel?: number | null;
};

type Hub = {
  id: number;
  code: string;
  name: string;
};

type ChargingPoint = {
  id: number;
  code: string;
  hubId: number;
  status: string;
  readiness: string;
  statusReason?: string | null;
  connectorType?: string | null;
  maxPowerKw?: number | null;
  currentPowerKw?: number | null;
  cableConnected?: boolean;
  connectedVehicleId?: number | null;
  connectedVehicleCode?: string | null;
  connectedVehicleBattery?: number | null;
  heldSessionId?: number | null;
  resourceVersion?: number;
  allocationVersion?: number;
};

type HubVehicle = {
  id: number;
  code: string;
  hubId?: number;
  ownershipType?: string;
  status: string;
  readiness: string;
  batteryLevel: number | null;
  cableConnected?: boolean;
};

type HubResourcesResponse = {
  hubId: number;
  chargingPoints: ChargingPoint[];
  vehicles: HubVehicle[];
};

type ActionModal = {
  session: Session;
  action: 'override' | 'pause' | 'resume' | 'stop';
};

type BayDisplayState = 'Available' | 'Reserved' | 'Active' | 'Paused' | 'OutOfService';

type ExitingCapsule = {
  sessionId: number;
  vehicleCode: string;
  pointCode: string | null;
  battery: number | null;
};

function getSourceBadge(requestSource?: string): { label: string; className: string } | null {
  if (!requestSource) return null;
  if (requestSource === 'MANUAL_STUDENT') {
    return { label: 'Yêu cầu sạc giữa chuyến', className: 'badge-info' };
  }
  if (requestSource === 'AUTO_POST_RETURN') {
    return { label: 'Tự động sau trả xe (< 80% pin)', className: 'badge-warning' };
  }
  if (requestSource === 'AUTO_HUB_SCAN') {
    return { label: 'Tự động quét Hub < 80%', className: 'badge-neutral' };
  }
  if (requestSource === 'PRIVATE_ADVANCE') {
    return { label: 'Lịch sạc xe cá nhân', className: 'badge-success' };
  }
  return { label: requestSource, className: 'badge-neutral' };
}

function getBatteryColor(soc: number): string {
  if (soc <= 20) return '#ef4444';
  if (soc <= 50) return '#f59e0b';
  if (soc < 80) return '#0ea5e9';
  return '#10b981';
}

function getOwnershipLabel(session: Session, vehicle?: HubVehicle): { label: string; isPrivate: boolean } {
  const isPrivate =
    vehicle?.ownershipType === 'PRIVATE' || session.requestSource === 'PRIVATE_ADVANCE';
  return { label: isPrivate ? 'Xe cá nhân' : 'Xe chia sẻ', isPrivate };
}

function sortQueuedSessions(list: Session[]): Session[] {
  return [...list].sort((a, b) => {
    const rankA = a.manualOverrideRank ?? Number.MAX_SAFE_INTEGER;
    const rankB = b.manualOverrideRank ?? Number.MAX_SAFE_INTEGER;
    if (rankA !== rankB) return rankA - rankB;
    if (b.priorityScore !== a.priorityScore) return b.priorityScore - a.priorityScore;
    return a.id - b.id;
  });
}

const OCC_CHARGING_STYLES = `
.occ-charging-shell {
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.occ-top-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 18px 20px;
  border-radius: 14px;
  background: linear-gradient(135deg, #0f172a 0%, #1e293b 65%, #0f2942 100%);
  color: #f8fafc;
  border: 1px solid rgba(56, 189, 248, 0.25);
  box-shadow: 0 10px 28px -8px rgba(15, 23, 42, 0.45);
}

.occ-top-title-group h2 {
  margin: 0;
  font-size: 20px;
  font-weight: 700;
  color: #ffffff;
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.occ-top-title-group p {
  margin: 5px 0 0 0;
  font-size: 12.5px;
  color: #94a3b8;
  max-width: 650px;
}

.occ-live-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.05em;
  padding: 3px 10px;
  border-radius: 9999px;
  background: rgba(16, 185, 129, 0.16);
  color: #34d399;
  border: 1px solid rgba(52, 211, 153, 0.35);
}

.occ-live-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #34d399;
  box-shadow: 0 0 8px #34d399;
  animation: occPulseBeacon 1.4s ease-in-out infinite;
}

.occ-top-controls {
  display: flex;
  align-items: flex-end;
  gap: 10px;
  flex-wrap: wrap;
}

.occ-hub-select-wrap {
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-width: 250px;
}

.occ-hub-select-label {
  font-size: 11px;
  font-weight: 700;
  text-transform: uppercase;
  letter-spacing: 0.06em;
  color: #7dd3fc;
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.occ-hub-select {
  background: rgba(15, 23, 42, 0.85) !important;
  color: #f8fafc !important;
  border: 1px solid rgba(56, 189, 248, 0.45) !important;
  border-radius: 9px !important;
  padding: 9px 12px !important;
  font-weight: 600;
  font-size: 13.5px;
  cursor: pointer;
}

.occ-hub-select:focus {
  border-color: #38bdf8 !important;
  box-shadow: 0 0 0 3px rgba(56, 189, 248, 0.25) !important;
}

.occ-kpi-strip {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 12px;
}

.occ-kpi-card {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.occ-kpi-label {
  font-size: 11.5px;
  font-weight: 600;
  color: #64748b;
  text-transform: uppercase;
  letter-spacing: 0.04em;
}

.occ-kpi-value {
  font-size: 20px;
  font-weight: 800;
  color: #0f172a;
  line-height: 1.2;
}

.occ-kpi-sub {
  font-size: 11.5px;
  color: #64748b;
}

/* Pneumatic Capsule Queue Tube + Intake Pipeline */
.occ-pipeline-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 340px;
  gap: 16px;
  align-items: stretch;
}

@media (max-width: 1100px) {
  .occ-pipeline-grid {
    grid-template-columns: 1fr;
  }
}

.occ-tube-panel {
  background: linear-gradient(180deg, #0b1220 0%, #111c30 100%);
  border: 1px solid #1e3a5f;
  border-radius: 14px;
  padding: 16px 18px;
  color: #e2e8f0;
  position: relative;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 14px;
  box-shadow: inset 0 1px 0 rgba(148, 163, 184, 0.15), 0 8px 24px -10px rgba(15, 23, 42, 0.55);
}

.occ-tube-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.occ-tube-title {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  color: #f8fafc;
  display: flex;
  align-items: center;
  gap: 8px;
}

.occ-tube-hint {
  font-size: 12px;
  color: #7dd3fc;
}

.occ-tube-assembly {
  display: flex;
  align-items: stretch;
  gap: 0;
  position: relative;
  min-height: 184px;
}

.occ-tube-cap {
  width: 78px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  padding: 10px 6px;
  background: linear-gradient(180deg, #475569 0%, #1e293b 48%, #334155 100%);
  border: 2px solid #64748b;
  position: relative;
  z-index: 2;
  gap: 6px;
}

.occ-tube-cap-exit {
  border-radius: 14px 4px 4px 14px;
  border-right: 3px solid #22d3ee;
  box-shadow: 0 0 18px rgba(34, 211, 238, 0.25);
}

.occ-tube-cap-intake {
  border-radius: 4px 14px 14px 4px;
  border-left: 3px solid #f59e0b;
  box-shadow: 0 0 16px rgba(245, 158, 11, 0.2);
}

.occ-tube-cap-label {
  font-size: 10px;
  font-weight: 800;
  letter-spacing: 0.06em;
  text-transform: uppercase;
  line-height: 1.25;
}

.occ-tube-chevrons {
  display: flex;
  align-items: center;
  gap: 2px;
  font-size: 13px;
  font-weight: 900;
  color: #22d3ee;
  animation: occFlowLeft 1.2s linear infinite;
}

.occ-tube-chevrons-intake {
  color: #fbbf24;
  animation: occFlowLeft 1.2s linear infinite;
}

.occ-pneumatic-tube {
  flex: 1;
  min-width: 0;
  position: relative;
  background: linear-gradient(
    180deg,
    rgba(226, 232, 240, 0.22) 0%,
    rgba(148, 163, 184, 0.08) 14%,
    rgba(15, 23, 42, 0.58) 38%,
    rgba(15, 23, 42, 0.72) 68%,
    rgba(186, 230, 253, 0.18) 92%,
    rgba(226, 232, 240, 0.28) 100%
  );
  border-top: 4px solid #94a3b8;
  border-bottom: 4px solid #64748b;
  box-shadow:
    inset 0 8px 18px rgba(255, 255, 255, 0.14),
    inset 0 -10px 18px rgba(0, 0, 0, 0.45),
    0 0 24px rgba(56, 189, 248, 0.12);
  padding: 16px 14px;
  display: flex;
  align-items: center;
  gap: 12px;
  overflow-x: auto;
  overflow-y: hidden;
  scrollbar-width: thin;
  scrollbar-color: #38bdf8 #0f172a;
}

.occ-pneumatic-tube::before {
  content: '';
  position: absolute;
  left: 0;
  right: 0;
  top: 10px;
  height: 10px;
  background: linear-gradient(90deg, rgba(255,255,255,0.06), rgba(255,255,255,0.24), rgba(255,255,255,0.06));
  pointer-events: none;
  border-radius: 999px;
}

.occ-pneumatic-tube::after {
  content: '';
  position: absolute;
  left: 0;
  right: 0;
  top: 50%;
  height: 2px;
  background: repeating-linear-gradient(
    90deg,
    rgba(56, 189, 248, 0.25) 0px,
    rgba(56, 189, 248, 0.25) 14px,
    transparent 14px,
    transparent 28px
  );
  transform: translateY(-50%);
  pointer-events: none;
  animation: occTubeAirflow 1.8s linear infinite;
}

.occ-tube-empty {
  width: 100%;
  text-align: center;
  color: #94a3b8;
  font-size: 13px;
  font-weight: 500;
  z-index: 1;
}

.occ-capsule {
  position: relative;
  z-index: 2;
  min-width: 220px;
  max-width: 240px;
  flex-shrink: 0;
  background: linear-gradient(155deg, rgba(30, 41, 59, 0.96) 0%, rgba(15, 23, 42, 0.98) 100%);
  border: 1.5px solid rgba(56, 189, 248, 0.45);
  border-radius: 14px;
  padding: 11px 13px;
  color: #f8fafc;
  cursor: grab;
  user-select: none;
  transition: transform 0.22s ease, border-color 0.18s ease, box-shadow 0.18s ease, opacity 0.18s ease;
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.18),
    0 6px 16px rgba(2, 6, 23, 0.55);
  animation: occCapsuleEnter 0.42s cubic-bezier(0.22, 1, 0.36, 1);
}

.occ-capsule:hover {
  transform: translateY(-2px);
  border-color: #38bdf8;
  box-shadow: 0 0 18px rgba(56, 189, 248, 0.32);
}

.occ-capsule:active {
  cursor: grabbing;
}

.occ-capsule-first {
  border-color: #22d3ee;
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.24),
    0 0 20px rgba(34, 211, 238, 0.35);
}

.occ-capsule-dragging {
  opacity: 0.42;
  transform: scale(0.96);
}

.occ-capsule-dragover {
  border-color: #fbbf24 !important;
  box-shadow: 0 0 0 3px rgba(251, 191, 36, 0.45), 0 0 20px rgba(251, 191, 36, 0.4) !important;
  transform: translateX(4px);
}

.occ-capsule-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  margin-bottom: 6px;
}

.occ-capsule-rank {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 11.5px;
  font-weight: 800;
  padding: 2px 8px;
  border-radius: 9999px;
  background: rgba(56, 189, 248, 0.22);
  color: #7dd3fc;
  border: 1px solid rgba(56, 189, 248, 0.45);
}

.occ-capsule-first .occ-capsule-rank {
  background: rgba(34, 211, 238, 0.25);
  color: #67e8f9;
  border-color: #22d3ee;
}

.occ-capsule-vehicle {
  font-size: 14px;
  font-weight: 800;
  color: #ffffff;
  display: flex;
  align-items: center;
  gap: 5px;
}

.occ-capsule-soc-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 11.5px;
  color: #cbd5e1;
  margin-bottom: 4px;
}

.occ-capsule-bar-bg {
  width: 100%;
  height: 7px;
  border-radius: 9999px;
  background: rgba(148, 163, 184, 0.2);
  overflow: hidden;
  margin-bottom: 8px;
}

.occ-capsule-bar-fill {
  height: 100%;
  border-radius: 9999px;
  transition: width 0.4s ease;
}

.occ-capsule-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 5px;
  font-size: 10.5px;
}

.occ-cap-tag {
  padding: 2px 6px;
  border-radius: 6px;
  font-weight: 700;
  font-size: 10px;
}

.occ-cap-tag-shared {
  background: rgba(14, 165, 233, 0.18);
  color: #7dd3fc;
  border: 1px solid rgba(14, 165, 233, 0.35);
}

.occ-cap-tag-private {
  background: rgba(16, 185, 129, 0.18);
  color: #6ee7b7;
  border: 1px solid rgba(16, 185, 129, 0.35);
}

.occ-cap-tag-urgent {
  background: rgba(239, 68, 68, 0.24);
  color: #fca5a5;
  border: 1px solid rgba(248, 113, 113, 0.45);
}

.occ-cap-override-btn {
  margin-left: auto;
  background: rgba(255, 255, 255, 0.08);
  color: #cbd5e1;
  border: 1px solid rgba(148, 163, 184, 0.3);
  border-radius: 6px;
  padding: 2px 7px;
  font-size: 10.5px;
  font-weight: 600;
}

.occ-cap-override-btn:hover {
  background: rgba(56, 189, 248, 0.22);
  color: #ffffff;
  border-color: #38bdf8;
}

/* Tube Exit Chute & Exiting Animation */
.occ-tube-exit-chute {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 12px;
  border-radius: 10px;
  background: rgba(15, 23, 42, 0.65);
  border: 1px dashed rgba(34, 211, 238, 0.35);
  font-size: 12px;
  color: #cbd5e1;
}

.occ-capsule-exiting {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 5px 12px;
  border-radius: 9999px;
  background: linear-gradient(90deg, rgba(6, 182, 212, 0.25), rgba(16, 185, 129, 0.25));
  border: 1px solid #22d3ee;
  color: #a5f3fc;
  font-weight: 700;
  font-size: 12px;
  animation: slideOutOfTube 1.1s cubic-bezier(0.22, 1, 0.36, 1) infinite alternate;
}

/* Intake Pending Approval Panel */
.occ-intake-panel {
  background: linear-gradient(180deg, #fffbeb 0%, #fef3c7 100%);
  border: 1.5px solid #f59e0b;
  border-radius: 14px;
  padding: 15px 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.occ-intake-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.occ-intake-header h3 {
  margin: 0;
  font-size: 14.5px;
  color: #92400e;
  display: flex;
  align-items: center;
  gap: 7px;
}

.occ-intake-list {
  display: flex;
  flex-direction: column;
  gap: 9px;
  max-height: 230px;
  overflow-y: auto;
}

.occ-intake-card {
  background: #ffffff;
  border: 1px solid #fde68a;
  border-radius: 10px;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  box-shadow: 0 2px 6px rgba(146, 64, 14, 0.06);
  transition: transform 0.32s ease, opacity 0.32s ease;
}

.occ-intake-card-sliding {
  animation: slideIntoTube 0.36s cubic-bezier(0.4, 0, 0.2, 1) forwards;
}

/* Charging Stations Grid */
.occ-bays-section {
  background: #0f172a;
  border: 1px solid #1e293b;
  border-radius: 14px;
  padding: 18px 20px;
  color: #f8fafc;
}

.occ-bays-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 16px;
}

.occ-bays-header h3 {
  margin: 0;
  font-size: 16px;
  font-weight: 700;
  color: #f8fafc;
  display: flex;
  align-items: center;
  gap: 8px;
}

.occ-bays-legend {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  font-size: 11.5px;
  color: #cbd5e1;
}

.occ-legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.occ-led {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  display: inline-block;
  flex-shrink: 0;
}

.occ-led-available {
  background: #22c55e;
  box-shadow: 0 0 10px #22c55e;
}

.occ-led-reserved {
  background: #f59e0b;
  box-shadow: 0 0 10px #f59e0b;
  animation: occPulseBeacon 1.5s ease-in-out infinite;
}

.occ-led-active {
  background: #22d3ee;
  box-shadow: 0 0 12px #22d3ee, 0 0 22px rgba(34, 211, 238, 0.7);
  animation: occPulseBeacon 1s ease-in-out infinite;
}

.occ-led-paused {
  background: #fb923c;
  box-shadow: 0 0 10px #fb923c;
}

.occ-led-out {
  background: #ef4444;
  box-shadow: 0 0 6px rgba(239, 68, 68, 0.6);
}

.occ-bays-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(290px, 1fr));
  gap: 14px;
}

.occ-bay-card {
  position: relative;
  border-radius: 13px;
  padding: 14px;
  background: linear-gradient(165deg, #1e293b 0%, #0f172a 100%);
  border: 1.5px solid #334155;
  display: flex;
  flex-direction: column;
  gap: 11px;
  transition: transform 0.2s ease, border-color 0.2s ease, box-shadow 0.2s ease;
}

.occ-bay-available {
  border-color: rgba(34, 197, 94, 0.45);
}

.occ-bay-reserved {
  border-color: rgba(245, 158, 11, 0.65);
  box-shadow: 0 0 18px rgba(245, 158, 11, 0.14);
}

.occ-bay-active {
  border-color: rgba(34, 211, 238, 0.8);
  box-shadow: 0 0 24px rgba(34, 211, 238, 0.2);
}

.occ-bay-paused {
  border-color: rgba(251, 146, 60, 0.65);
}

.occ-bay-out {
  border-color: rgba(239, 68, 68, 0.45);
  background: linear-gradient(165deg, #1f2430 0%, #14171f 100%);
  opacity: 0.85;
}

.occ-bay-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.occ-bay-id {
  display: flex;
  align-items: center;
  gap: 8px;
}

.occ-bay-code {
  font-size: 16px;
  font-weight: 800;
  color: #ffffff;
  letter-spacing: 0.02em;
}

.occ-bay-connector {
  font-size: 11px;
  color: #94a3b8;
  font-weight: 600;
}

.occ-bay-power {
  font-size: 12px;
  font-weight: 700;
  color: #7dd3fc;
  background: rgba(14, 165, 233, 0.14);
  border: 1px solid rgba(56, 189, 248, 0.3);
  border-radius: 8px;
  padding: 3px 8px;
}

/* Cable & Vehicle Visual inside Bay */
.occ-bay-stage {
  background: rgba(2, 6, 23, 0.55);
  border: 1px solid rgba(148, 163, 184, 0.18);
  border-radius: 10px;
  padding: 11px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-height: 118px;
  justify-content: center;
}

.occ-plug-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.occ-charger-pillar {
  width: 40px;
  height: 52px;
  border-radius: 8px;
  background: linear-gradient(180deg, #334155, #1e293b);
  border: 1.5px solid #475569;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  color: #22d3ee;
  flex-shrink: 0;
  position: relative;
}

.occ-charger-pillar-paused {
  color: #fb923c;
  border-color: #fb923c;
}

.occ-cable-svg {
  flex: 1;
  height: 26px;
  min-width: 44px;
  overflow: visible;
}

.occ-cable-flow {
  stroke-dasharray: 8 6;
  animation: occElectricPulse 0.9s linear infinite;
  filter: drop-shadow(0 0 6px #22d3ee);
}

.occ-ev-dock {
  background: rgba(30, 41, 59, 0.9);
  border: 1px solid rgba(56, 189, 248, 0.4);
  border-radius: 9px;
  padding: 7px 10px;
  min-width: 112px;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.occ-ev-code {
  font-size: 13px;
  font-weight: 800;
  color: #ffffff;
  display: flex;
  align-items: center;
  gap: 5px;
}

.occ-ev-model {
  font-size: 10.5px;
  color: #94a3b8;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 120px;
}

/* Charging Battery Pulse Bar */
.occ-soc-wrap {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.occ-soc-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  color: #e2e8f0;
  font-weight: 600;
}

.occ-soc-bar {
  width: 100%;
  height: 11px;
  border-radius: 9999px;
  background: rgba(148, 163, 184, 0.2);
  border: 1px solid rgba(148, 163, 184, 0.25);
  overflow: hidden;
  position: relative;
}

.occ-soc-fill-charging {
  height: 100%;
  border-radius: 9999px;
  background: linear-gradient(90deg, #06b6d4 0%, #10b981 50%, #34d399 100%);
  background-size: 200% 100%;
  box-shadow: 0 0 12px rgba(16, 185, 129, 0.65);
  transition: width 0.5s ease;
  animation: chargingBatteryPulse 1.6s ease-in-out infinite;
  position: relative;
}

.occ-soc-fill-charging::after {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(90deg, transparent 0%, rgba(255, 255, 255, 0.45) 50%, transparent 100%);
  animation: occBatteryShimmer 1.4s linear infinite;
}

.occ-soc-fill-paused {
  height: 100%;
  border-radius: 9999px;
  background: linear-gradient(90deg, #ea580c, #f59e0b);
  transition: width 0.4s ease;
}

/* Reserved Approach Animation */
.occ-approach-track {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 9px;
  background: rgba(245, 158, 11, 0.1);
  border: 1px dashed rgba(245, 158, 11, 0.5);
}

.occ-approach-car {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: #fde68a;
  font-weight: 800;
  font-size: 13px;
  animation: occApproachMove 1.4s ease-in-out infinite;
}

.occ-bay-actions {
  display: flex;
  gap: 8px;
  margin-top: auto;
}

.occ-bay-btn {
  flex: 1;
  padding: 6px 10px !important;
  font-size: 12px !important;
  border-radius: 8px !important;
}

@keyframes occPulseBeacon {
  0%, 100% { opacity: 1; transform: scale(1); }
  50% { opacity: 0.55; transform: scale(1.18); }
}

@keyframes occElectricPulse {
  from { stroke-dashoffset: 28; }
  to { stroke-dashoffset: 0; }
}

@keyframes chargingBatteryPulse {
  0%, 100% { filter: brightness(1); box-shadow: 0 0 10px rgba(34, 211, 238, 0.55); }
  50% { filter: brightness(1.22); box-shadow: 0 0 18px rgba(52, 211, 153, 0.9); }
}

@keyframes occBatteryShimmer {
  0% { transform: translateX(-100%); }
  100% { transform: translateX(100%); }
}

@keyframes occTubeAirflow {
  from { background-position: 0 0; }
  to { background-position: -28px 0; }
}

@keyframes occFlowLeft {
  0%, 100% { transform: translateX(2px); opacity: 0.7; }
  50% { transform: translateX(-4px); opacity: 1; }
}

@keyframes occApproachMove {
  0%, 100% { transform: translateX(-4px); }
  50% { transform: translateX(5px); }
}

@keyframes slideIntoTube {
  0% {
    opacity: 1;
    transform: translateX(0) scale(1);
  }
  100% {
    opacity: 0;
    transform: translateX(-90px) scale(0.76);
  }
}

@keyframes occCapsuleEnter {
  0% {
    opacity: 0;
    transform: translateX(48px) scale(0.86);
  }
  100% {
    opacity: 1;
    transform: translateX(0) scale(1);
  }
}

@keyframes slideOutOfTube {
  0% {
    transform: translateX(6px);
    opacity: 0.85;
  }
  100% {
    transform: translateX(-10px);
    opacity: 1;
  }
}
`;

export function RealCharging({ operator = false }: { operator?: boolean }) {
  const [items, setItems] = useState<Session[]>([]);
  const [trips, setTrips] = useState<ActiveTrip[]>([]);
  const [hubs, setHubs] = useState<Hub[]>([]);
  const [selectedHubId, setSelectedHubId] = useState<string>('');
  const [chargingPoints, setChargingPoints] = useState<ChargingPoint[]>([]);
  const [hubVehicles, setHubVehicles] = useState<HubVehicle[]>([]);

  const [vehicle, setVehicle] = useState('');
  const [hub, setHub] = useState('');
  const [urgency, setUrgency] = useState(0.7);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [busy, setBusy] = useState(false);

  // Modal / Inline Action State for Operator
  const [actionModal, setActionModal] = useState<ActionModal | null>(null);
  const [actionReason, setActionReason] = useState('');
  const [actionRank, setActionRank] = useState(1);

  // Pneumatic Tube & Drag-and-Drop States
  const [draggedSessionId, setDraggedSessionId] = useState<number | null>(null);
  const [dragOverSessionId, setDragOverSessionId] = useState<number | null>(null);
  const [enteringTubeIds, setEnteringTubeIds] = useState<number[]>([]);
  const [exitingCapsule, setExitingCapsule] = useState<ExitingCapsule | null>(null);
  const [sessionFilter, setSessionFilter] = useState<'all' | 'live' | 'history'>('all');

  const pollingInFlight = useRef(false);
  const operatorPollingInFlight = useRef(false);
  const isReorderingRef = useRef(false);
  const prevQueuedIdsRef = useRef<number[]>([]);
  const exitTimeoutRef = useRef<number | null>(null);
  const operatorRequestSeqRef = useRef(0);
  const operatorAbortRef = useRef<AbortController | null>(null);

  const loadOperatorData = useCallback(async (hubIdStr: string, signal?: AbortSignal) => {
    if (!hubIdStr) return;
    const seq = ++operatorRequestSeqRef.current;
    const numericHubId = Number(hubIdStr);
    const [res, sess] = await Promise.all([
      api.request<HubResourcesResponse>(`/occ/monitoring/hubs/${numericHubId}/resources`, { signal }),
      api.request<{ items: Session[] }>('/occ/charging/sessions', {
        query: { hubId: numericHubId, size: 100 },
        signal
      })
    ]);
    if (signal?.aborted || seq !== operatorRequestSeqRef.current) return;
    setChargingPoints(res.chargingPoints || []);
    setHubVehicles(res.vehicles || []);
    setItems(sess.items || []);
  }, []);

  const loadStudentData = useCallback(async (signal?: AbortSignal) => {
    const [p, t, h] = await Promise.all([
      api.request<{ items: Session[] }>('/charging/sessions', { signal }),
      api.request<{ items: ActiveTrip[] }>('/trips/history', { signal }).catch(err => {
        if (err instanceof Error && err.name === 'AbortError') throw err;
        return { items: [] };
      }),
      api.request<Hub[]>('/catalog/hubs', { signal }).catch(err => {
        if (err instanceof Error && err.name === 'AbortError') throw err;
        return [];
      })
    ]);
    if (signal?.aborted) return;
    setItems(p.items || []);
    setTrips(t.items || []);
    setHubs(h || []);
  }, []);

  const load = useCallback(async () => {
    if (operator) {
      if (selectedHubId) {
        operatorAbortRef.current?.abort();
        const controller = new AbortController();
        operatorAbortRef.current = controller;
        await loadOperatorData(selectedHubId, controller.signal);
      }
      return;
    }
    await loadStudentData();
  }, [operator, selectedHubId, loadOperatorData, loadStudentData]);

  // Initial load: fetch Hub list once for Operator, or student data for User
  useEffect(() => {
    const controller = new AbortController();
    if (operator) {
      api.request<Hub[]>('/catalog/hubs', { signal: controller.signal })
        .then(h => {
          if (controller.signal.aborted) return;
          const list = h || [];
          setHubs(list);
          if (list.length > 0) {
            setSelectedHubId(prev =>
              prev && list.some(item => String(item.id) === prev) ? prev : String(list[0].id)
            );
          }
        })
        .catch(e => {
          if (e instanceof Error && e.name === 'AbortError') return;
          setError(e instanceof Error ? e.message : 'Không thể tải danh sách Hub.');
        });
    } else {
      loadStudentData(controller.signal).catch(e => {
        if (e instanceof Error && e.name === 'AbortError') return;
        setError(e instanceof Error ? e.message : 'Không thể tải dữ liệu.');
      });
    }
    return () => controller.abort();
  }, [operator, loadStudentData]);

  // Reload cleanly when operator changes selectedHubId, clearing stale Hub resources immediately
  useEffect(() => {
    if (!operator || !selectedHubId) return;
    operatorAbortRef.current?.abort();
    const controller = new AbortController();
    operatorAbortRef.current = controller;
    setChargingPoints([]);
    setHubVehicles([]);
    setItems([]);
    prevQueuedIdsRef.current = [];
    setExitingCapsule(null);
    loadOperatorData(selectedHubId, controller.signal).catch(e => {
      if (e instanceof Error && e.name === 'AbortError') return;
      setError(e instanceof Error ? e.message : 'Không thể tải dữ liệu Hub.');
    });
    return () => controller.abort();
  }, [operator, selectedHubId, loadOperatorData]);

  // Real-time polling for Operator (every 2.5s)
  useEffect(() => {
    if (!operator || !selectedHubId) return;
    let activePollController: AbortController | null = null;
    const timer = window.setInterval(async () => {
      if (operatorPollingInFlight.current || isReorderingRef.current) return;
      operatorPollingInFlight.current = true;
      activePollController = new AbortController();
      try {
        await loadOperatorData(selectedHubId, activePollController.signal);
      } catch {
        // Ignore transient or aborted polling errors
      } finally {
        operatorPollingInFlight.current = false;
      }
    }, 2500);
    return () => {
      window.clearInterval(timer);
      activePollController?.abort();
      operatorPollingInFlight.current = false;
    };
  }, [operator, selectedHubId, loadOperatorData]);

  // Clean up exit banner timeout on unmount
  useEffect(() => {
    return () => {
      if (exitTimeoutRef.current !== null) {
        window.clearTimeout(exitTimeoutRef.current);
      }
    };
  }, []);

  const activeTrips = useMemo(
    () => (trips || []).filter(t => t.status === 'Active'),
    [trips]
  );

  useEffect(() => {
    if (operator) return;
    if (activeTrips.length > 0) {
      setVehicle(prev =>
        prev && activeTrips.some(t => String(t.vehicleId) === prev)
          ? prev
          : String(activeTrips[0].vehicleId)
      );
    } else {
      setVehicle('');
    }
  }, [operator, activeTrips]);

  useEffect(() => {
    if (operator) return;
    if (hubs.length > 0) {
      setHub(prev =>
        prev && hubs.some(h => String(h.id) === prev)
          ? prev
          : String(hubs[0].id)
      );
    }
  }, [operator, hubs]);

  const hasLiveSessions = items.some(s => ['Queued', 'Scheduled', 'Active'].includes(s.status));
  const shouldPollStudent = !operator && (activeTrips.length > 0 || hasLiveSessions);

  useEffect(() => {
    if (!shouldPollStudent) return;
    const timer = window.setInterval(async () => {
      if (pollingInFlight.current) return;
      pollingInFlight.current = true;
      try {
        const [p, t] = await Promise.all([
          api.request<{ items: Session[] }>('/charging/sessions'),
          api.request<{ items: ActiveTrip[] }>('/trips/history')
        ]);
        setItems(p.items || []);
        setTrips(t.items || []);
      } catch {
        // Ignore transient polling errors
      } finally {
        pollingInFlight.current = false;
      }
    }, 2000);
    return () => window.clearInterval(timer);
  }, [shouldPollStudent]);

  // Derived operator views for selected Hub
  const hubSessions = useMemo(() => {
    if (!operator) return items;
    if (!selectedHubId) return items;
    const hid = Number(selectedHubId);
    return items.filter(s => s.hubId === hid);
  }, [operator, items, selectedHubId]);

  const pendingSessions = useMemo(
    () => hubSessions.filter(s => s.status === 'PendingApproval'),
    [hubSessions]
  );

  const queuedSessions = useMemo(
    () => sortQueuedSessions(hubSessions.filter(s => s.status === 'Queued' || s.status === 'Scheduled')),
    [hubSessions]
  );

  // Detect capsule exiting the pneumatic tube (Queued -> Scheduled / Active)
  useEffect(() => {
    if (!operator) return;
    const prevIds = prevQueuedIdsRef.current;
    const currentQueuedIds = new Set(queuedSessions.map(s => s.id));
    if (prevIds.length > 0) {
      const transitioned = hubSessions.find(
        s =>
          prevIds.includes(s.id) &&
          !currentQueuedIds.has(s.id) &&
          ['Scheduled', 'Active'].includes(s.status)
      );
      if (transitioned) {
        setExitingCapsule({
          sessionId: transitioned.id,
          vehicleCode: transitioned.vehicleCode,
          pointCode: transitioned.pointCode,
          battery: transitioned.currentBatteryLevel ?? transitioned.batteryAtRequest
        });
        if (exitTimeoutRef.current !== null) {
          window.clearTimeout(exitTimeoutRef.current);
        }
        exitTimeoutRef.current = window.setTimeout(() => {
          setExitingCapsule(null);
        }, 4200);
      }
    }
    prevQueuedIdsRef.current = queuedSessions.map(s => s.id);
  }, [operator, queuedSessions, hubSessions]);

  const filteredOperatorSessions = useMemo(() => {
    if (sessionFilter === 'live') {
      return hubSessions.filter(s =>
        ['PendingApproval', 'Queued', 'Scheduled', 'Active', 'Paused'].includes(s.status)
      );
    }
    if (sessionFilter === 'history') {
      return hubSessions.filter(
        s => !['PendingApproval', 'Queued', 'Scheduled', 'Active', 'Paused'].includes(s.status)
      );
    }
    return hubSessions;
  }, [hubSessions, sessionFilter]);

  const selectedVehicleId = Number(vehicle);
  const hasOpenSessionForVehicle =
    Boolean(selectedVehicleId) &&
    items.some(
      s =>
        s.vehicleId === selectedVehicleId &&
        ['Queued', 'Scheduled', 'Active', 'Paused'].includes(s.status)
    );

  async function requestMidTripCharging(e: FormEvent) {
    e.preventDefault();
    if (!vehicle || !hub) {
      setError('Vui lòng chọn phương tiện đang đi và Hub sạc.');
      return;
    }
    if (!Number.isFinite(urgency) || urgency < 0 || urgency > 1) {
      setError('Hệ số khẩn cấp phải nằm trong khoảng từ 0 đến 1.');
      return;
    }
    if (hasOpenSessionForVehicle) {
      setError('Phương tiện này hiện đã có phiên sạc đang mở.');
      return;
    }

    setBusy(true);
    setError('');
    setNotice('');
    try {
      await api.request('/charging/requests', {
        method: 'POST',
        body: {
          commandId: crypto.randomUUID(),
          vehicleId: Number(vehicle),
          hubId: Number(hub),
          urgencyFactor: urgency
        }
      });
      await load();
      setNotice('Đã gửi yêu cầu sạc giữa chuyến thành công! Hệ thống đã đưa xe vào hàng chờ ưu tiên.');
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể gửi yêu cầu sạc.');
    } finally {
      setBusy(false);
    }
  }

  async function cancel(s: Session) {
    if (!window.confirm(`Bạn có chắc chắn muốn hủy yêu cầu sạc phiên #${s.id} (Xe ${s.vehicleCode})?`)) return;
    setBusy(true);
    setError('');
    try {
      await api.request(`/charging/sessions/${s.id}/cancel`, {
        method: 'POST',
        body: { commandId: crypto.randomUUID(), expectedVersion: s.version }
      });
      await load();
      setNotice(`Đã hủy phiên sạc #${s.id} cho xe ${s.vehicleCode}.`);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể hủy.');
    } finally {
      setBusy(false);
    }
  }

  async function checkInSession(s: Session) {
    setBusy(true);
    setError('');
    setNotice('');
    try {
      await api.request(`/charging/sessions/${s.id}/check-in`, {
        method: 'POST',
        body: { commandId: crypto.randomUUID(), expectedVersion: s.version }
      });
      await load();
      setNotice(`Đã nhận sạc cho xe ${s.vehicleCode}. Phiên sạc #${s.id} đã chuyển sang trạng thái Active.`);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể nhận sạc.');
    } finally {
      setBusy(false);
    }
  }

  async function approveSession(s: Session) {
    setBusy(true);
    setError('');
    setNotice('');
    setEnteringTubeIds(prev => (prev.includes(s.id) ? prev : [...prev, s.id]));
    try {
      // Allow slideIntoTube visual feedback before API update completes
      await new Promise(resolve => window.setTimeout(resolve, 320));
      await api.request(`/occ/charging/sessions/${s.id}/approve`, {
        method: 'POST',
        body: {
          commandId: crypto.randomUUID(),
          expectedVersion: s.version,
          reason: `Điều hành viên phê duyệt xe ${s.vehicleCode} vào hàng đợi sạc`
        }
      });
      await load();
      setNotice(`Đã duyệt xe ${s.vehicleCode} trượt vào ống hàng đợi sạc (Queued).`);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể phê duyệt yêu cầu sạc.');
    } finally {
      setEnteringTubeIds(prev => prev.filter(id => id !== s.id));
      setBusy(false);
    }
  }

  async function rejectSession(s: Session) {
    if (!window.confirm(`Bạn có chắc chắn muốn từ chối yêu cầu sạc xe ${s.vehicleCode}?`)) return;
    setBusy(true);
    setError('');
    setNotice('');
    try {
      await api.request(`/occ/charging/sessions/${s.id}/reject`, {
        method: 'POST',
        body: {
          commandId: crypto.randomUUID(),
          expectedVersion: s.version,
          reason: `Từ chối yêu cầu sạc xe ${s.vehicleCode}`
        }
      });
      await load();
      setNotice(`Đã từ chối yêu cầu sạc xe ${s.vehicleCode}.`);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể từ chối yêu cầu sạc.');
    } finally {
      setBusy(false);
    }
  }

  async function schedule() {
    setBusy(true);
    setError('');
    setNotice('');
    try {
      await api.request('/occ/charging/recalculate', { method: 'POST' });
      await load();
      setNotice('Đã tính toán lại thứ tự ưu tiên và phân bổ cổng sạc khả dụng.');
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể chạy lập lịch.');
    } finally {
      setBusy(false);
    }
  }

  async function submitOperatorAction(e: FormEvent) {
    e.preventDefault();
    if (!actionModal) return;
    const { session: s, action } = actionModal;
    if (!actionReason.trim()) {
      setError('Vui lòng nhập lý do thực hiện thao tác.');
      return;
    }

    setBusy(true);
    setError('');
    try {
      if (action === 'override') {
        const rank = Number(actionRank);
        if (!Number.isInteger(rank) || rank < 1 || rank > 1000) {
          setError('Thứ hạng không hợp lệ (1–1000).');
          setBusy(false);
          return;
        }
        await api.request(`/occ/charging/sessions/${s.id}/override`, {
          method: 'POST',
          body: {
            commandId: crypto.randomUUID(),
            expectedVersion: s.version,
            reason: actionReason.trim(),
            manualOverrideRank: rank,
            emergencyOverride: true,
            overrideExpiresAt: new Date(Date.now() + 60 * 60 * 1000).toISOString()
          }
        });
        setNotice('Đã cập nhật thứ hạng ưu tiên thành công.');
      } else {
        let versions: unknown[] = [];
        if (action === 'resume') {
          const detail = await api.request<{
            vehicles: { id: number; resourceVersion: number; allocationVersion: number }[];
            chargingPoints: { id: number; resourceVersion: number; allocationVersion: number }[];
          }>(`/occ/monitoring/hubs/${s.hubId}/resources`);
          const v = detail.vehicles.find(x => x.id === s.vehicleId);
          const p = detail.chargingPoints.find(x => x.id === s.chargingPointId);
          if (!v || !p) throw new Error('Không tìm thấy xe hoặc cổng để tiếp tục.');
          versions = [
            {
              resourceType: 'VEHICLE',
              resourceId: v.id,
              expectedResourceVersion: v.resourceVersion,
              expectedAllocationVersion: v.allocationVersion
            },
            {
              resourceType: 'CHARGING_POINT',
              resourceId: p.id,
              expectedResourceVersion: p.resourceVersion,
              expectedAllocationVersion: p.allocationVersion
            }
          ];
        }
        await api.request(`/occ/charging/sessions/${s.id}/${action}`, {
          method: 'POST',
          body: {
            commandId: crypto.randomUUID(),
            expectedVersion: s.version,
            reason: actionReason.trim(),
            versions
          }
        });
        setNotice(`Đã cập nhật trạng thái phiên sạc (${action}) thành công.`);
      }
      setActionModal(null);
      setActionReason('');
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Không thể thực hiện thao tác.');
    } finally {
      setBusy(false);
    }
  }

  // HTML5 Drag & Drop handlers for Pneumatic Capsule Queue Tube
  function handleCapsuleDragStart(e: DragEvent<HTMLDivElement>, sessionId: number) {
    if (busy) {
      e.preventDefault();
      return;
    }
    setDraggedSessionId(sessionId);
    e.dataTransfer.effectAllowed = 'move';
    e.dataTransfer.setData('text/plain', String(sessionId));
  }

  function handleCapsuleDragOver(e: DragEvent<HTMLDivElement>, targetSessionId: number) {
    e.preventDefault();
    e.dataTransfer.dropEffect = 'move';
    if (dragOverSessionId !== targetSessionId) {
      setDragOverSessionId(targetSessionId);
    }
  }

  function handleCapsuleDragEnd() {
    setDraggedSessionId(null);
    setDragOverSessionId(null);
  }

  async function handleCapsuleDrop(e: DragEvent<HTMLDivElement>, targetSessionId: number) {
    e.preventDefault();
    const rawId = e.dataTransfer.getData('text/plain');
    const sourceId = draggedSessionId ?? (rawId ? Number(rawId) : null);
    setDraggedSessionId(null);
    setDragOverSessionId(null);

    if (!sourceId || sourceId === targetSessionId || !selectedHubId) return;

    const fromIndex = queuedSessions.findIndex(s => s.id === sourceId);
    const toIndex = queuedSessions.findIndex(s => s.id === targetSessionId);
    if (fromIndex === -1 || toIndex === -1) return;

    const reordered = [...queuedSessions];
    const [moved] = reordered.splice(fromIndex, 1);
    reordered.splice(toIndex, 0, moved);
    const reorderedSessionIds = reordered.map(s => s.id);

    const previousItems = items;
    // Optimistically update queue order immediately on UI
    const rankById = new Map<number, number>();
    reorderedSessionIds.forEach((id, idx) => rankById.set(id, idx + 1));

    setItems(prev =>
      prev.map(item =>
        rankById.has(item.id)
          ? {
            ...item,
            manualOverrideRank: rankById.get(item.id) ?? item.manualOverrideRank,
            emergencyOverride: true
          }
          : item
      )
    );

    isReorderingRef.current = true;
    setError('');
    try {
      await api.request('/occ/charging/reorder', {
        method: 'POST',
        body: {
          hubId: Number(selectedHubId),
          sessionIds: reorderedSessionIds
        }
      });
      setNotice('Đã cập nhật thứ tự ưu tiên hàng đợi trong ống.');
      await loadOperatorData(selectedHubId);
    } catch (err) {
      setItems(previousItems);
      setError(err instanceof Error ? err.message : 'Không thể cập nhật thứ tự hàng đợi.');
    } finally {
      isReorderingRef.current = false;
    }
  }

  // Render Student View unchanged when operator === false
  if (!operator) {
    return (
      <section className="m-stack">
        {error && (
          <p className="m-alert m-alert-error" role="alert">
            {error}
          </p>
        )}
        {notice && (
          <p className="m-alert m-alert-success" role="status">
            {notice}
          </p>
        )}

        <div className="m-card m-booking-box">
          <div className="m-section-title">
            <IconBattery size={15} />
            <span>Sạc xe giữa chuyến</span>
          </div>

          {activeTrips.length === 0 ? (
            <div className="m-empty-box">
              <span>Chưa có chuyến đi đang chạy</span>
              <Link to="/student/catalog" className="m-btn-primary" style={{ textDecoration: 'none' }}>
                Thuê xe
              </Link>
            </div>
          ) : (
            <form onSubmit={requestMidTripCharging} className="m-stack-sm">
              <div className="m-form-grid-2">
                <label className="m-field">
                  <span className="m-field-label">Xe đang chạy</span>
                  <select
                    value={vehicle}
                    onChange={e => setVehicle(e.target.value)}
                    disabled={busy}
                    required
                  >
                    {activeTrips.map(t => (
                      <option key={t.id} value={t.vehicleId}>
                        {t.vehicleCode} · {t.batteryLevel ?? '--'}%
                      </option>
                    ))}
                  </select>
                </label>

                <label className="m-field">
                  <span className="m-field-label">Hub sạc</span>
                  <select
                    value={hub}
                    onChange={e => setHub(e.target.value)}
                    disabled={busy || hubs.length === 0}
                    required
                  >
                    {hubs.length === 0 ? (
                      <option value="">Đang tải...</option>
                    ) : (
                      hubs.map(h => (
                        <option key={h.id} value={h.id}>
                          {h.code} · {h.name}
                        </option>
                      ))
                    )}
                  </select>
                </label>
              </div>

              <label className="m-field">
                <span className="m-field-label">Mức khẩn cấp ({urgency})</span>
                <input
                  type="range"
                  min={0}
                  max={1}
                  step={0.1}
                  value={urgency}
                  onChange={e => setUrgency(Number(e.target.value))}
                  disabled={busy}
                  style={{ padding: 0 }}
                />
              </label>

              {hasOpenSessionForVehicle && (
                <div className="m-alert m-alert-info">Xe này đã có phiên sạc đang mở</div>
              )}

              <button
                type="submit"
                className="m-btn-primary m-btn-block"
                disabled={busy || !vehicle || !hub || hasOpenSessionForVehicle}
              >
                <IconCharging size={15} /> {busy ? 'Đang gửi...' : 'Gửi yêu cầu sạc'}
              </button>
            </form>
          )}
        </div>

        {items.length === 0 && <div className="m-empty-box">Chưa có phiên sạc</div>}

        {items.map(s => {
          const canCheckIn = s.status === 'Scheduled' && s.requestSource === 'PRIVATE_ADVANCE';
          const canCancel =
            ['Queued', 'Scheduled'].includes(s.status) &&
            s.requestSource !== 'AUTO_POST_RETURN' &&
            s.requestSource !== 'AUTO_HUB_SCAN';
          const battery = s.currentBatteryLevel ?? s.batteryAtRequest;
          const pct = battery != null ? Math.max(0, Math.min(100, battery)) : 0;

          return (
            <div className="m-schedule-card" key={s.id}>
              <div className="m-schedule-top">
                <div className="m-schedule-id">
                  <strong>{s.vehicleCode}</strong>
                  <span className="m-pill m-pill-neutral">#{s.id}</span>
                </div>
                <span
                  data-status={s.status}
                  className={`m-pill ${s.status === 'Active'
                    ? 'm-pill-green'
                    : s.status === 'Queued' || s.status === 'PendingApproval'
                      ? 'm-pill-amber'
                      : ['Paused', 'InterruptedByFault', 'Expired'].includes(s.status)
                        ? 'm-pill-red'
                        : ['Completed', 'Cancelled'].includes(s.status)
                          ? 'm-pill-neutral'
                          : 'm-pill-blue'
                    }`}
                >
                  {formatChargingSessionStatus(s.status)}
                </span>
              </div>

              <div className="m-schedule-meta">
                <span>{s.hubName || s.hubCode}</span>
                <span>·</span>
                <span>
                  <IconPlug size={12} /> {s.pointCode || 'Chờ cổng'}
                </span>
                <span>·</span>
                <span>
                  Pin: <strong>{battery != null ? `${battery}%` : '--'}</strong>
                </span>
              </div>

              {s.status === 'Active' && (
                <div className="m-mini-progress">
                  <div className="m-mini-progress-fill good" style={{ width: `${pct}%` }} />
                </div>
              )}

              {(canCheckIn || canCancel) && (
                <div className="m-schedule-actions">
                  {canCheckIn && (
                    <button
                      type="button"
                      disabled={busy}
                      className="m-btn-success"
                      onClick={() => checkInSession(s)}
                    >
                      Nhận sạc
                    </button>
                  )}
                  {canCancel && (
                    <button
                      type="button"
                      disabled={busy}
                      className="m-btn-danger-outline"
                      onClick={() => cancel(s)}
                    >
                      Hủy
                    </button>
                  )}
                </div>
              )}
            </div>
          );
        })}
      </section>
    );
  }

  // Operator OCC View
  const activeCount = hubSessions.filter(s => s.status === 'Active').length;
  const availablePointsCount = chargingPoints.filter(cp => cp.status === 'Available').length;
  const selectedHubObj = hubs.find(h => String(h.id) === selectedHubId);

  return (
    <section className="card form occ-charging-shell">
      <style>{OCC_CHARGING_STYLES}</style>

      {/* 1. Top Command Header & Hub Dropdown Selector */}
      <div className="occ-top-bar">
        <div className="occ-top-title-group">
          <h2>
            <IconCharging size={21} style={{ color: '#22d3ee' }} />
            <span>Quản lý Phiên Sạc Thông Minh</span>
            <span className="occ-live-pill">
              <span className="occ-live-dot" />
              LIVE · 2.5s
            </span>
          </h2>
          <p>
            Trung tâm Điều hành Vận hành (OCC): Thứ tự các phiên sạc, kéo thả độ ưu tiên và giám sát trụ sạc theo thời gian thực.
          </p>
        </div>

        <div className="occ-top-controls">
          <label className="occ-hub-select-wrap">
            <span className="occ-hub-select-label">
              <IconHub size={13} /> Chọn trạm Hub điều hành
            </span>
            <select
              className="occ-hub-select"
              value={selectedHubId}
              onChange={e => setSelectedHubId(e.target.value)}
              disabled={hubs.length === 0}
            >
              {hubs.length === 0 ? (
                <option value="">Đang tải danh sách Hub...</option>
              ) : (
                hubs.map(h => (
                  <option key={h.id} value={h.id}>
                    {h.code} · {h.name}
                  </option>
                ))
              )}
            </select>
          </label>

          <button
            type="button"
            className="secondary"
            disabled={busy}
            onClick={() => schedule()}
            title="Tính lại hàng đợi và phân bổ cổng sạc"
          >
            <IconCharging size={15} />
            <span>Tính lại hàng đợi</span>
          </button>

          <button
            type="button"
            className="secondary"
            disabled={busy || !selectedHubId}
            onClick={() => load()}
            title="Làm mới dữ liệu ngay"
          >
            <IconRefresh size={15} />
          </button>
        </div>
      </div>

      {error && (
        <p className="catalog-error" role="alert" style={{ margin: 0 }}>
          {error}
        </p>
      )}
      {notice && (
        <p className="catalog-notice" role="status" style={{ margin: 0 }}>
          {notice}
        </p>
      )}

      {/* Hub Quick Telemetry KPIs */}
      <div className="occ-kpi-strip">
        <div className="occ-kpi-card">
          <span className="occ-kpi-label">Hub đang xem</span>
          <span className="occ-kpi-value" style={{ fontSize: '16px', color: '#1e40af' }}>
            {selectedHubObj ? `${selectedHubObj.code} · ${selectedHubObj.name}` : '--'}
          </span>
          <span className="occ-kpi-sub">Chỉ hiển thị tài nguyên thuộc Hub này</span>
        </div>
        <div className="occ-kpi-card">
          <span className="occ-kpi-label">Trụ sạc sẵn sàng</span>
          <span className="occ-kpi-value" style={{ color: '#059669' }}>
            {availablePointsCount} / {chargingPoints.length}
          </span>
          <span className="occ-kpi-sub">Đang hoạt động: {activeCount} phiên đang sạc</span>
        </div>
        <div className="occ-kpi-card">
          <span className="occ-kpi-label">Trong ống hàng đợi</span>
          <span className="occ-kpi-value" style={{ color: '#0284c7' }}>
            {queuedSessions.length} xe
          </span>
          <span className="occ-kpi-sub">Kéo thả để đổi ưu tiên</span>
        </div>
        <div className="occ-kpi-card">
          <span className="occ-kpi-label">Pin yếu chờ duyệt</span>
          <span className="occ-kpi-value" style={{ color: pendingSessions.length > 0 ? '#d97706' : '#64748b' }}>
            {pendingSessions.length} yêu cầu
          </span>
          <span className="occ-kpi-sub">Cửa vào ống (Tube Intake)</span>
        </div>
      </div>

      {/* Operator Inline Action Modal (override / pause / resume / stop) */}
      {actionModal && (
        <form
          onSubmit={submitOperatorAction}
          style={{
            background: '#f8fafc',
            border: '2px solid #2563eb',
            borderRadius: '12px',
            padding: '18px 20px',
            boxShadow: '0 8px 24px -6px rgba(37, 99, 235, 0.2)'
          }}
        >
          <h4 style={{ marginTop: 0, marginBottom: '12px', color: '#1e40af', fontSize: '15px' }}>
            Thao tác điều hành:{' '}
            {actionModal.action === 'override'
              ? 'Ghi đè thứ hạng ưu tiên khẩn cấp'
              : actionModal.action === 'pause'
                ? 'Tạm dừng phiên sạc'
                : actionModal.action === 'resume'
                  ? 'Tiếp tục phiên sạc'
                  : 'Kết thúc sạc'}{' '}
            — Phiên #{actionModal.session.id} (Xe {actionModal.session.vehicleCode})
          </h4>

          {actionModal.action === 'override' && (
            <div style={{ marginBottom: '12px' }}>
              <label>
                Thứ hạng ưu tiên khẩn cấp (1: Cao nhất, 1–1000):
                <input
                  type="number"
                  min={1}
                  max={1000}
                  required
                  value={actionRank}
                  onChange={e => setActionRank(Number(e.target.value))}
                />
              </label>
            </div>
          )}

          <div style={{ marginBottom: '12px' }}>
            <label>
              Lý do vận hành (Nhật ký kiểm toán / Audit Log):
              <input
                type="text"
                required
                maxLength={500}
                placeholder="Nhập lý do thực hiện thao tác..."
                value={actionReason}
                onChange={e => setActionReason(e.target.value)}
              />
            </label>
          </div>

          <div style={{ display: 'flex', gap: '10px' }}>
            <button type="submit" disabled={busy}>
              Xác nhận thực hiện
            </button>
            <button
              type="button"
              className="secondary"
              disabled={busy}
              onClick={() => {
                setActionModal(null);
                setActionReason('');
              }}
            >
              Hủy bỏ
            </button>
          </div>
        </form>
      )}

      {/* 2. Pneumatic Capsule Queue Tube & Tube Intake (PendingApproval) */}
      <div className="occ-pipeline-grid">
        {/* Pneumatic Capsule Tube */}
        <div className="occ-tube-panel">
          <div className="occ-tube-header">
            <div>
              <h3 className="occ-tube-title">
                <IconCharging size={17} style={{ color: '#38bdf8' }} />
                <span>Thứ tự các phiên sạc ({queuedSessions.length} phiên)</span>
              </h3>
              <span className="occ-tube-hint">
                Kéo &amp; thả trực tiếp các ô lịch sạc bên dưới để thay đổi độ ưu tiên sạc (#1 vào trụ trước)
              </span>
            </div>
            {queuedSessions.length > 0 && (
              <span className="badge badge-info" style={{ fontWeight: 700 }}>
                Đầu hàng đợi #1: {queuedSessions[0].vehicleCode}
              </span>
            )}
          </div>

          <div className="occ-tube-assembly">
            {/* Tube Exit (Left -> Points to Charging Bays below) */}
            <div className="occ-tube-cap occ-tube-cap-exit" title="Đầu ra hướng tới các trụ sạc">
              <span className="occ-tube-cap-label" style={{ color: '#67e8f9' }}>
                CỬA RA
              </span>
              <span className="occ-tube-chevrons">««</span>
              <span style={{ fontSize: '9.5px', color: '#94a3b8', fontWeight: 600 }}>
                TRỤ SẠC ↓
              </span>
            </div>

            {/* Glass Metallic Tube Interior */}
            <div className="occ-pneumatic-tube">
              {queuedSessions.length === 0 ? (
                <div className="occ-tube-empty">
                  Hàng đợi hiện đang trống — duyệt xe từ cửa vào hoặc chờ yêu cầu sạc mới.
                </div>
              ) : (
                queuedSessions.map((s, idx) => {
                  const soc = s.currentBatteryLevel ?? s.batteryAtRequest ?? 0;
                  const pct = Math.max(0, Math.min(100, soc));
                  const barColor = getBatteryColor(pct);
                  const matchedVehicle = hubVehicles.find(v => v.id === s.vehicleId);
                  const ownership = getOwnershipLabel(s, matchedVehicle);
                  const isUrgent =
                    Boolean(s.emergencyOverride) ||
                    s.manualOverrideRank !== null ||
                    pct <= 20;

                  return (
                    <div
                      key={s.id}
                      draggable={!busy}
                      onDragStart={e => handleCapsuleDragStart(e, s.id)}
                      onDragOver={e => handleCapsuleDragOver(e, s.id)}
                      onDrop={e => handleCapsuleDrop(e, s.id)}
                      onDragEnd={handleCapsuleDragEnd}
                      title="Kéo &amp; thả ô lịch sạc này để thay đổi thứ tự ưu tiên"
                      className={`occ-capsule ${idx === 0 ? 'occ-capsule-first' : ''} ${draggedSessionId === s.id ? 'occ-capsule-dragging' : ''
                        } ${dragOverSessionId === s.id ? 'occ-capsule-dragover' : ''}`}
                    >
                      <div className="occ-capsule-top">
                        <div style={{ display: 'flex', alignItems: 'center', gap: '5px' }}>
                          <span className="occ-capsule-rank">
                            {idx === 0 ? '#1 ƯU TIÊN' : `#${idx + 1}`}
                          </span>
                          <span
                            style={{
                              fontSize: '10px',
                              padding: '1px 6px',
                              borderRadius: '4px',
                              fontWeight: 600,
                              background: s.status === 'Scheduled' ? 'rgba(34, 211, 238, 0.2)' : 'rgba(251, 191, 36, 0.2)',
                              color: s.status === 'Scheduled' ? '#67e8f9' : '#fde047',
                              border: `1px solid ${s.status === 'Scheduled' ? 'rgba(34, 211, 238, 0.4)' : 'rgba(251, 191, 36, 0.4)'}`
                            }}
                          >
                            {s.status === 'Scheduled' ? 'Đã xếp lịch' : 'Chờ cấp trụ'}
                          </span>
                        </div>
                        <span style={{ fontSize: '11px', color: '#94a3b8', cursor: 'grab', userSelect: 'none' }} title="Kéo để đổi vị trí">
                          ⠿ Kéo
                        </span>
                      </div>

                      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', margin: '4px 0 6px 0' }}>
                        <span className="occ-capsule-vehicle">
                          <IconCar size={15} style={{ color: '#38bdf8' }} />
                          {s.vehicleCode}
                        </span>
                        <span style={{ fontSize: '10.5px', color: '#94a3b8', fontFamily: 'monospace' }}>
                          {s.code ? (s.code.length > 13 ? s.code.substring(0, 13) + '...' : s.code) : `Lịch #${s.id}`}
                        </span>
                      </div>

                      <div style={{ display: 'flex', alignItems: 'center', gap: '4px', fontSize: '11px', color: '#cbd5e1', marginBottom: '5px' }}>
                        <IconClock size={12} style={{ color: '#38bdf8' }} />
                        <span>
                          {s.scheduledStartTime
                            ? `Dự kiến: ${new Date(s.scheduledStartTime).toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' })}`
                            : 'Vào trụ ngay khi trống'}
                        </span>
                      </div>

                      <div className="occ-capsule-soc-row">
                        <span>SoC: <strong style={{ color: '#ffffff' }}>{pct}%</strong></span>
                        <span>Điểm: <strong style={{ color: '#7dd3fc' }}>{typeof s.priorityScore === 'number' ? s.priorityScore.toFixed(2) : s.priorityScore}</strong></span>
                      </div>

                      <div className="occ-capsule-bar-bg">
                        <div
                          className="occ-capsule-bar-fill"
                          style={{ width: `${pct}%`, background: barColor }}
                        />
                      </div>

                      <div className="occ-capsule-meta">
                        <span
                          className={`occ-cap-tag ${ownership.isPrivate ? 'occ-cap-tag-private' : 'occ-cap-tag-shared'
                            }`}
                        >
                          {ownership.label}
                        </span>
                        {isUrgent && (
                          <span className="occ-cap-tag occ-cap-tag-urgent">
                            {s.manualOverrideRank ? `Khẩn #${s.manualOverrideRank}` : 'Khẩn cấp'}
                          </span>
                        )}
                        <button
                          type="button"
                          className="occ-cap-override-btn"
                          disabled={busy}
                          onClick={ev => {
                            ev.stopPropagation();
                            setActionModal({ session: s, action: 'override' });
                            setActionReason('Ưu tiên điều hành khẩn cấp');
                            setActionRank(idx + 1);
                          }}
                        >
                          Ưu tiên
                        </button>
                      </div>
                    </div>
                  );
                })
              )}
            </div>

            {/* Tube Intake Mouth (Right -> Connected to Pending Approval) */}
            <div className="occ-tube-cap occ-tube-cap-intake" title="Cửa tiếp nhận xe chờ duyệt">
              <span className="occ-tube-cap-label" style={{ color: '#fde68a' }}>
                CỬA VÀO
              </span>
              <span className="occ-tube-chevrons occ-tube-chevrons-intake">««</span>
              <span style={{ fontSize: '9.5px', color: '#cbd5e1', fontWeight: 600 }}>
                TIẾP NHẬN
              </span>
            </div>
          </div>

          {/* Tube Exit Conduit Indicator */}
          <div className="occ-tube-exit-chute">
            <span style={{ display: 'inline-flex', alignItems: 'center', gap: '6px' }}>
              <IconArrowRight size={14} style={{ color: '#22d3ee', transform: 'rotate(90deg)' }} />
              <span>
                Phiên sạc ở đầu thứ tự (#1) sẽ tự động được điều phối vào Trụ sạc khả dụng tại Hub{' '}
                <strong>{selectedHubObj?.code || ''}</strong>
              </span>
            </span>

            {exitingCapsule ? (
              <div className="occ-capsule-exiting">
                <IconCar size={14} />
                <span>
                  Xe {exitingCapsule.vehicleCode} bắt đầu phiên sạc → Trụ{' '}
                  {exitingCapsule.pointCode || 'khả dụng'}!
                </span>
              </div>
            ) : queuedSessions.length > 0 ? (
              <span style={{ fontSize: '11.5px', color: '#94a3b8' }}>
                Kế tiếp vào trụ: <strong style={{ color: '#67e8f9' }}>{queuedSessions[0].vehicleCode}</strong>
              </span>
            ) : null}
          </div>
        </div>

        {/* Tube Intake Panel: Pending Approval */}
        <div className="occ-intake-panel">
          <div className="occ-intake-header">
            <h3>
              <IconBattery size={17} />
              <span>Tiếp nhận · Chờ duyệt ({pendingSessions.length})</span>
            </h3>
            <span className="badge badge-warning" style={{ fontWeight: 700 }}>
              Pin &lt; 80%
            </span>
          </div>

          <p style={{ margin: 0, fontSize: '12px', color: '#78350f', lineHeight: 1.45 }}>
            Xe pin yếu tại trạm chờ duyệt. Nhấn <strong>✓ Duyệt vào hàng đợi</strong> để đưa xe vào thứ tự các phiên sạc.
          </p>

          {pendingSessions.length === 0 ? (
            <div
              style={{
                flex: 1,
                display: 'grid',
                placeItems: 'center',
                padding: '18px',
                background: 'rgba(255,255,255,0.65)',
                borderRadius: '10px',
                border: '1px dashed #f59e0b',
                fontSize: '12.5px',
                color: '#92400e',
                textAlign: 'center'
              }}
            >
              Không có xe pin yếu đang chờ duyệt tại Hub này.
            </div>
          ) : (
            <div className="occ-intake-list">
              {pendingSessions.map(s => {
                const isSliding = enteringTubeIds.includes(s.id);
                const soc = s.currentBatteryLevel ?? s.batteryAtRequest ?? 0;
                return (
                  <div
                    key={s.id}
                    className={`occ-intake-card ${isSliding ? 'occ-intake-card-sliding' : ''}`}
                  >
                    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '8px' }}>
                      <strong style={{ fontSize: '13.5px', color: '#1e293b' }}>
                        {s.vehicleCode} {s.vehicleModel ? `· ${s.vehicleModel}` : ''}
                      </strong>
                      <span className="badge badge-warning" style={{ fontWeight: 700 }}>
                        Pin {soc}%
                      </span>
                    </div>
                    <div style={{ fontSize: '11.5px', color: '#64748b' }}>
                      Phiên #{s.id} · Nguồn: {getSourceBadge(s.requestSource)?.label || 'Quét trạm'}
                    </div>
                    <div style={{ display: 'flex', gap: '7px' }}>
                      <button
                        type="button"
                        disabled={busy}
                        className="btn-success"
                        style={{ flex: 1, padding: '6px 10px', fontSize: '12px' }}
                        onClick={() => approveSession(s)}
                      >
                        <IconCheck size={13} /> Duyệt vào hàng đợi
                      </button>
                      <button
                        type="button"
                        disabled={busy}
                        className="secondary"
                        style={{ padding: '6px 10px', fontSize: '12px', color: '#dc2626' }}
                        onClick={() => rejectSession(s)}
                      >
                        Từ chối
                      </button>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </div>

      {/* 3. Charging Stations / Bays Grid */}
      <div className="occ-bays-section">
        <div className="occ-bays-header">
          <h3>
            <IconPlug size={18} style={{ color: '#22d3ee' }} />
            <span>
              Khu vực Trụ sạc Hub {selectedHubObj?.code || ''} ({chargingPoints.length} trụ)
            </span>
          </h3>

          <div className="occ-bays-legend">
            <span className="occ-legend-item">
              <span className="occ-led occ-led-available" /> Sẵn sàng
            </span>
            <span className="occ-legend-item">
              <span className="occ-led occ-led-reserved" /> Đã giữ cổng
            </span>
            <span className="occ-legend-item">
              <span className="occ-led occ-led-active" /> Đang sạc
            </span>
            <span className="occ-legend-item">
              <span className="occ-led occ-led-paused" /> Tạm dừng
            </span>
            <span className="occ-legend-item">
              <span className="occ-led occ-led-out" /> Ngừng phục vụ
            </span>
          </div>
        </div>

        {chargingPoints.length === 0 ? (
          <div style={{ textAlign: 'center', padding: '28px', color: '#94a3b8', fontSize: '13.5px' }}>
            Chưa có dữ liệu trụ sạc cho Hub đang chọn.
          </div>
        ) : (
          <div className="occ-bays-grid">
            {chargingPoints.map(cp => {
              // 1. Find live session with strict priority:
              // - First: Session currently held on this point
              // - Second: Active session on this point
              // - Third: Paused session on this point
              // - Fourth: Scheduled session on this point (only if port is reserved for it)
              const liveSession =
              (cp.heldSessionId != null ? hubSessions.find(s => s.id === cp.heldSessionId) : null) ||
                hubSessions.find(s => s.status === 'Active' && s.chargingPointId === cp.id) ||
                hubSessions.find(s => s.status === 'Paused' && s.chargingPointId === cp.id) ||
                (cp.status === 'Reserved' ? hubSessions.find(s => s.status === 'Scheduled' && s.chargingPointId === cp.id) : null) ||
                null;

              // 2. Find connected vehicle:
              // - First: Vehicle physically connected to cp.connectedVehicleId
              // - Second: Vehicle associated with liveSession
              const connectedVehicle =
              (cp.connectedVehicleId != null ? hubVehicles.find(v => v.id === cp.connectedVehicleId) : null) ||
                (liveSession?.vehicleId != null ? hubVehicles.find(v => v.id === liveSession.vehicleId) : null) ||
                null;

              let displayState: BayDisplayState = 'Available';
              if (cp.status === 'OutOfService') {
                displayState = 'OutOfService';
              } else if (liveSession?.status === 'Paused' || (cp.status === 'Occupied' && liveSession?.status === 'Paused')) {
                displayState = 'Paused';
              } else if (liveSession?.status === 'Active' || cp.status === 'Occupied' || cp.cableConnected) {
                displayState = 'Active';
              } else if (cp.status === 'Reserved' || (liveSession?.status === 'Scheduled' && cp.heldSessionId === liveSession.id)) {
                displayState = 'Reserved';
              } else {
                displayState = 'Available';
              }

              const ledClass =
                displayState === 'Active'
                  ? 'occ-led-active'
                  : displayState === 'Reserved'
                    ? 'occ-led-reserved'
                    : displayState === 'Paused'
                      ? 'occ-led-paused'
                      : displayState === 'OutOfService'
                        ? 'occ-led-out'
                        : 'occ-led-available';

              const cardClass =
                displayState === 'Active'
                  ? 'occ-bay-active'
                  : displayState === 'Reserved'
                    ? 'occ-bay-reserved'
                    : displayState === 'Paused'
                      ? 'occ-bay-paused'
                      : displayState === 'OutOfService'
                        ? 'occ-bay-out'
                        : 'occ-bay-available';

              const currentKw = Number(liveSession?.currentPowerKw ?? cp.currentPowerKw ?? 0);
              const maxKw = Number(cp.maxPowerKw ?? 0);
              const soc =
                connectedVehicle?.batteryLevel ??
                cp.connectedVehicleBattery ??
                liveSession?.currentBatteryLevel ??
                liveSession?.batteryAtRequest ??
                0;
              const pct = Math.max(0, Math.min(100, soc));
              const displayVehicleCode =
              cp.connectedVehicleCode ||
                connectedVehicle?.code ||
                liveSession?.vehicleCode ||
                'Đang chờ xe';

              return (
                <div key={cp.id} className={`occ-bay-card ${cardClass}`}>
                  <div className="occ-bay-top">
                    <div className="occ-bay-id">
                      <span className={`occ-led ${ledClass}`} title={displayState} />
                      <div>
                        <div className="occ-bay-code">{cp.code}</div>
                        <div className="occ-bay-connector" data-status={displayState}>
                          {cp.connectorType || 'STANDARD / AC'} · {formatChargingPointStatus(displayState)}
                        </div>
                      </div>
                    </div>

                    <span className="occ-bay-power">
                      {currentKw > 0 ? `${currentKw} kW` : maxKw > 0 ? `Max ${maxKw} kW` : '0 kW'}
                    </span>
                  </div>

                  {/* Bay Interior Visualization */}
                  <div className="occ-bay-stage">
                    {displayState === 'Active' && (
                      <>
                        <div className="occ-plug-row">
                          <div className="occ-charger-pillar" title="Trụ đang cấp điện">
                            <IconCharging size={20} />
                          </div>

                          <svg className="occ-cable-svg" viewBox="0 0 120 28" preserveAspectRatio="none">
                            <path
                              d="M 2 14 C 35 26, 85 2, 118 14"
                              fill="none"
                              stroke="rgba(34, 211, 238, 0.28)"
                              strokeWidth="5"
                              strokeLinecap="round"
                            />
                            <path
                              d="M 2 14 C 35 26, 85 2, 118 14"
                              fill="none"
                              stroke="#22d3ee"
                              strokeWidth="3"
                              strokeLinecap="round"
                              className="occ-cable-flow"
                            />
                          </svg>

                          <div className="occ-ev-dock">
                            <span className="occ-ev-code">
                              <IconCar size={14} style={{ color: '#22d3ee' }} />
                              {displayVehicleCode}
                            </span>
                            <span className="occ-ev-model">
                              {liveSession?.vehicleModel || 'Đang nạp điện'}
                            </span>
                          </div>
                        </div>

                        <div className="occ-soc-wrap">
                          <div className="occ-soc-head">
                            <span style={{ display: 'inline-flex', alignItems: 'center', gap: '4px', color: '#67e8f9' }}>
                              <IconCharging size={13} /> Đang sạc pin
                            </span>
                            <strong style={{ color: '#34d399', fontSize: '13.5px' }}>{pct}%</strong>
                          </div>
                          <div className="occ-soc-bar">
                            <div className="occ-soc-fill-charging" style={{ width: `${pct}%` }} />
                          </div>
                        </div>
                      </>
                    )}

                    {displayState === 'Paused' && (
                      <>
                        <div className="occ-plug-row">
                          <div className="occ-charger-pillar occ-charger-pillar-paused" title="Trụ tạm dừng">
                            <IconPlug size={18} />
                          </div>

                          <svg className="occ-cable-svg" viewBox="0 0 120 28" preserveAspectRatio="none">
                            <path
                              d="M 2 14 C 35 26, 85 2, 118 14"
                              fill="none"
                              stroke="#fb923c"
                              strokeWidth="3"
                              strokeDasharray="4 4"
                              strokeLinecap="round"
                            />
                          </svg>

                          <div className="occ-ev-dock" style={{ borderColor: 'rgba(251, 146, 60, 0.5)' }}>
                            <span className="occ-ev-code">
                              <IconCar size={14} style={{ color: '#fb923c' }} />
                              {displayVehicleCode}
                            </span>
                            <span className="occ-ev-model">Tạm dừng sạc</span>
                          </div>
                        </div>

                        <div className="occ-soc-wrap">
                          <div className="occ-soc-head">
                            <span style={{ color: '#fdba74' }}>Tạm dừng</span>
                            <strong style={{ color: '#fdba74' }}>{pct}%</strong>
                          </div>
                          <div className="occ-soc-bar">
                            <div className="occ-soc-fill-paused" style={{ width: `${pct}%` }} />
                          </div>
                        </div>
                      </>
                    )}

                    {displayState === 'Reserved' && (
                      <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
                        <div style={{ fontSize: '12px', color: '#fcd34d', fontWeight: 700 }}>
                          Đã giữ cổng · Xe đang tiến vào trạm
                        </div>
                        <div className="occ-approach-track">
                          <span className="occ-approach-car">
                            <IconCar size={16} />
                            <span>{displayVehicleCode}</span>
                          </span>
                          <span style={{ color: '#fbbf24', fontWeight: 900, letterSpacing: '2px' }}>
                            »»»
                          </span>
                          <span style={{ fontSize: '11.5px', color: '#fde68a', fontWeight: 700 }}>
                            {cp.code}
                          </span>
                        </div>
                        <div style={{ fontSize: '11.5px', color: '#94a3b8' }}>
                          Pin hiện tại: <strong style={{ color: '#fde68a' }}>{pct}%</strong> · Chờ cắm cáp
                        </div>
                      </div>
                    )}

                    {displayState === 'Available' && (
                      <div style={{ textAlign: 'center', color: '#86efac', fontSize: '12.5px' }}>
                        <div style={{ fontWeight: 700, marginBottom: '4px' }}>Cổng trống & Sẵn sàng</div>
                        <div style={{ fontSize: '11.5px', color: '#94a3b8' }}>
                          Sẵn sàng tiếp nhận xe từ đầu ra ống hàng đợi
                        </div>
                      </div>
                    )}

                    {displayState === 'OutOfService' && (
                      <div style={{ textAlign: 'center', color: '#fca5a5', fontSize: '12.5px' }}>
                        <div style={{ display: 'inline-flex', alignItems: 'center', gap: '5px', fontWeight: 700, marginBottom: '4px' }}>
                          <IconAlertTriangle size={14} /> Ngừng phục vụ
                        </div>
                        <div style={{ fontSize: '11.5px', color: '#94a3b8' }}>
                          {cp.statusReason || 'Bảo trì hoặc sự cố phần cứng'}
                        </div>
                      </div>
                    )}
                  </div>

                  {/* Quick Actions on Station Card */}
                  {liveSession && displayState === 'Active' && (
                    <div className="occ-bay-actions">
                      <button
                        type="button"
                        disabled={busy}
                        className="secondary occ-bay-btn"
                        onClick={() => {
                          setActionModal({ session: liveSession, action: 'pause' });
                          setActionReason('Tạm dừng điều độ kỹ thuật');
                        }}
                      >
                        Tạm dừng
                      </button>
                      <button
                        type="button"
                        disabled={busy}
                        className="btn-danger occ-bay-btn"
                        onClick={() => {
                          setActionModal({ session: liveSession, action: 'stop' });
                          setActionReason('Kết thúc sạc theo yêu cầu');
                        }}
                      >
                        Dừng sạc
                      </button>
                    </div>
                  )}

                  {liveSession && displayState === 'Paused' && (
                    <div className="occ-bay-actions">
                      <button
                        type="button"
                        disabled={busy}
                        className="btn-success occ-bay-btn"
                        onClick={() => {
                          setActionModal({ session: liveSession, action: 'resume' });
                          setActionReason('Tiếp tục phiên sạc');
                        }}
                      >
                        Tiếp tục sạc
                      </button>
                      <button
                        type="button"
                        disabled={busy}
                        className="btn-danger occ-bay-btn"
                        onClick={() => {
                          setActionModal({ session: liveSession, action: 'stop' });
                          setActionReason('Kết thúc sạc theo yêu cầu');
                        }}
                      >
                        Dừng sạc
                      </button>
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        )}
      </div>

      {/* 4. Detailed Sessions List for Selected Hub */}
      <div>
        <div
          style={{
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            flexWrap: 'wrap',
            gap: '10px',
            marginBottom: '12px'
          }}
        >
          <h3 style={{ margin: 0, fontSize: '15.5px', color: '#0f172a' }}>
            Chi tiết Phiên Sạc tại Hub {selectedHubObj?.code || ''} ({filteredOperatorSessions.length})
          </h3>
          <div style={{ display: 'flex', gap: '6px' }}>
            {(
              [
                ['all', 'Tất cả'],
                ['live', 'Đang xử lý'],
                ['history', 'Đã kết thúc']
              ] as const
            ).map(([key, label]) => (
              <button
                key={key}
                type="button"
                className={sessionFilter === key ? '' : 'secondary'}
                style={{ padding: '5px 12px', fontSize: '12px' }}
                onClick={() => setSessionFilter(key)}
              >
                {label}
              </button>
            ))}
          </div>
        </div>

        {filteredOperatorSessions.length === 0 ? (
          <div className="student-row" style={{ color: '#64748b' }}>
            Chưa có phiên sạc nào phù hợp bộ lọc tại Hub này.
          </div>
        ) : (
          filteredOperatorSessions.map(s => {
            const sourceBadge = getSourceBadge(s.requestSource);
            return (
              <div className="student-row" key={s.id}>
                <div>
                  <div
                    style={{
                      display: 'flex',
                      alignItems: 'center',
                      gap: '10px',
                      marginBottom: '6px',
                      flexWrap: 'wrap'
                    }}
                  >
                    <span className="badge badge-neutral" style={{ fontSize: '12px', fontWeight: 700 }}>
                      Phiên #{s.id}
                    </span>
                    <strong style={{ fontSize: '15px', color: '#1e293b' }}>
                      Xe: {s.vehicleCode} {s.vehicleModel ? `(${s.vehicleModel})` : ''} · Trạm:{' '}
                      {s.hubName || s.hubCode}
                    </strong>
                    <span
                      data-status={s.status}
                      className={`badge ${s.status === 'Active'
                        ? 'badge-success'
                        : s.status === 'PendingApproval' || s.status === 'Queued'
                          ? 'badge-warning'
                          : ['Paused', 'InterruptedByFault', 'Expired'].includes(s.status)
                            ? 'badge-danger'
                            : ['Completed', 'Cancelled'].includes(s.status)
                              ? 'badge-neutral'
                              : 'badge-info'
                        }`}
                    >
                      {formatChargingSessionStatus(s.status)}
                    </span>
                    <span className={`badge ${s.cableConnected ? 'badge-success' : 'badge-neutral'}`}>
                      <IconPlug size={12} /> {s.cableConnected ? 'Đã cắm cáp' : 'Chưa cắm cáp'}
                    </span>
                    {sourceBadge && <span className={`badge ${sourceBadge.className}`}>{sourceBadge.label}</span>}
                  </div>

                  <p style={{ fontSize: '13px', color: '#475569' }}>
                    Cổng sạc: <strong>{s.pointCode || 'Chưa cấp cổng'}</strong> · Pin hiện tại:{' '}
                    <strong>
                      {(() => {
                        const battery = s.currentBatteryLevel ?? s.batteryAtRequest;
                        return battery === null || battery === undefined ? 'N/A' : `${battery}%`;
                      })()}
                    </strong>
                    {s.currentBatteryLevel !== null &&
                      s.currentBatteryLevel !== undefined &&
                      s.batteryAtRequest !== null && <span> (khi yêu cầu: {s.batteryAtRequest}%)</span>}
                  </p>
                  {s.scheduledStartTime && s.scheduledEndTime && (
                    <p
                      style={{
                        fontSize: '12.5px',
                        color: '#64748b',
                        display: 'flex',
                        alignItems: 'center',
                        gap: '6px',
                        marginTop: '3px'
                      }}
                    >
                      <IconClock size={14} />
                      Lịch dự kiến: {new Date(s.scheduledStartTime).toLocaleTimeString('vi-VN')} →{' '}
                      {new Date(s.scheduledEndTime).toLocaleTimeString('vi-VN')}
                    </p>
                  )}
                  <p style={{ fontSize: '12px', color: '#64748b', marginTop: '3px' }}>
                    Điểm ưu tiên tính toán: <strong>{s.priorityScore}</strong>
                    {s.manualOverrideRank ? ` (Ghi đè hạng #${s.manualOverrideRank})` : ''}
                  </p>

                  {s.status === 'PendingApproval' && (
                    <div style={{ display: 'flex', gap: '8px', marginTop: '10px' }}>
                      <button
                        type="button"
                        disabled={busy}
                        className="btn-success"
                        onClick={() => approveSession(s)}
                      >
                        ✓ Duyệt vào ống (Queue)
                      </button>
                      <button
                        type="button"
                        disabled={busy}
                        className="secondary"
                        style={{ color: '#dc2626' }}
                        onClick={() => rejectSession(s)}
                      >
                        Từ chối
                      </button>
                    </div>
                  )}

                  {s.status === 'Queued' && (
                    <button
                      type="button"
                      disabled={busy}
                      className="secondary"
                      style={{ marginTop: '8px' }}
                      onClick={() => {
                        setActionModal({ session: s, action: 'override' });
                        setActionReason('Ưu tiên điều hành khẩn cấp');
                        setActionRank(1);
                      }}
                    >
                      Đổi ưu tiên khẩn cấp
                    </button>
                  )}

                  {s.status === 'Scheduled' && (
                    <p style={{ color: '#0369a1', fontSize: '13px', margin: '8px 0 0 0', fontWeight: 500 }}>
                      Đã cấp cổng <strong>{s.pointCode || 'khả dụng'}</strong>. Hệ thống tự động kết nối và tiến hành sạc pin.
                    </p>
                  )}

                  {s.status === 'Active' && (
                    <button
                      type="button"
                      disabled={busy}
                      className="secondary"
                      style={{ marginTop: '8px' }}
                      onClick={() => {
                        setActionModal({ session: s, action: 'pause' });
                        setActionReason('Tạm dừng điều độ kỹ thuật');
                      }}
                    >
                      Tạm dừng
                    </button>
                  )}

                  {s.status === 'Paused' && (
                    <button
                      type="button"
                      disabled={busy}
                      className="btn-success"
                      style={{ marginTop: '8px' }}
                      onClick={() => {
                        setActionModal({ session: s, action: 'resume' });
                        setActionReason('Tiếp tục phiên sạc');
                      }}
                    >
                      Tiếp tục sạc
                    </button>
                  )}

                  {['Active', 'Paused'].includes(s.status) && (
                    <button
                      type="button"
                      disabled={busy}
                      className="btn-danger"
                      style={{ marginLeft: '8px', marginTop: '8px' }}
                      onClick={() => {
                        setActionModal({ session: s, action: 'stop' });
                        setActionReason('Kết thúc sạc theo yêu cầu');
                      }}
                    >
                      Kết thúc phiên
                    </button>
                  )}
                </div>
              </div>
            );
          })
        )}
      </div>
    </section>
  );
}
