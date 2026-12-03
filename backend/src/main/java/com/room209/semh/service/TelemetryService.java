package com.room209.semh.service;

import static com.room209.semh.common.Db.*;

import com.room209.semh.api.dto.telemetry.*;
import com.room209.semh.common.*;
import com.room209.semh.common.enums.*;
import com.room209.semh.common.exception.BusinessException;
import com.room209.semh.domain.entity.User;
import com.room209.semh.domain.policy.ResourceEligibilityPolicy;
import com.room209.semh.security.CurrentUser.Actor;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class TelemetryService {
    private final CommandService commands;
    private final ResourceAllocationService allocation;
    private final Db db;
    private final Json json;
    private final Clock clock;
    private final IncidentService incidents;
    private final ChargingService charging;
    private final ReservationService reservations;
    private final AuditService audit;
    private final String mode;

    public TelemetryService(
            CommandService commands,
            ResourceAllocationService allocation,
            Db db,
            Json json,
            Clock clock,
            IncidentService incidents,
            ChargingService charging,
            ReservationService reservations,
            AuditService audit,
            @Value("${semh.mode:STANDARD}") String mode) {
        this.commands = commands;
        this.allocation = allocation;
        this.db = db;
        this.json = json;
        this.clock = clock;
        this.incidents = incidents;
        this.charging = charging;
        this.reservations = reservations;
        this.audit = audit;
        this.mode = mode;
    }

    private void checkNoActiveSessionOnPoint(Map<String, Object> point) {
        check(
                point.get("held_session_id") == null
                        || db.count(
                                "select count(*) from charging_sessions where id=? and status='Active'",
                                point.get("held_session_id")) == 0,
                "SESSION_ACTIVE",
                "Không thể rút cáp khi phiên sạc đang Active");
    }

    private void guard(long operator) {
        guardRole(
                operator,
                "role='Operator'",
                "Chỉ Operator hoạt động trong DEMO/TESTING được tiêm sự kiện");
    }

    private void guardVerify(long actorId) {
        guardRole(
                actorId,
                "role in ('Operator','Admin')",
                "Chỉ Operator hoặc Admin hoạt động trong DEMO/TESTING được xác minh tài nguyên");
    }

    private void guardRole(long actorId, String rolePredicate, String message) {
        if (!Set.of("DEMO", "TESTING").contains(mode)
                || db.count("select count(*) from system_configs where id=1 and testing_demo_enabled") != 1
                || db.count(
                        "select count(*) from users where id=? and " + rolePredicate + " and status='Active'",
                        actorId) != 1)
            throw new BusinessException(403, "DEMO_FORBIDDEN", message);
    }

    @Transactional
    public Object inject(Actor actor, DemoEventRequest request) {
        guard(actor.id());
        var old = db.rows("select * from demo_jobs where event_id=? for update", request.eventId());
        if (!old.isEmpty()) {
            check(
                    id(old.getFirst(), "operator_id") == actor.id()
                            && json.canonical(json.read(old.getFirst().get("request_json").toString()))
                                    .equals(json.canonical(request)),
                    "EVENT_ID_REUSED",
                    "eventId đã dùng với nội dung khác");
            return status(request.eventId());
        }
        int inserted = db.jdbc.update(
                "insert into demo_jobs(event_id,operator_id,request_json,scheduled_at) values"
                        + " (?,?,?::jsonb,?) on conflict do nothing",
                request.eventId(),
                actor.id(),
                json.write(request),
                OffsetDateTime.now(clock)
                        .truncatedTo(java.time.temporal.ChronoUnit.MICROS)
                        .plusSeconds(request.delaySeconds()));
        if (inserted == 0) {
            var existing = db.row("select * from demo_jobs where event_id=?", request.eventId());
            check(
                    id(existing, "operator_id") == actor.id()
                            && json.canonical(json.read(existing.get("request_json").toString()))
                                    .equals(json.canonical(request)),
                    "EVENT_ID_REUSED",
                    "eventId đã dùng với nội dung khác");
            return status(request.eventId());
        }
        if (request.delaySeconds() == 0) {
            var result = process(actor.id(), convert(request));
            db.jdbc.update(
                    "update demo_jobs set status='COMPLETED',processed_at=?,result_json=?::jsonb where"
                            + " event_id=?",
                    OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                    json.write(result),
                    request.eventId());
            return result;
        }
        return status(request.eventId());
    }

    private TelemetryRequest convert(DemoEventRequest r) {
        return new TelemetryRequest(
                r.eventId(),
                r.eventType().equals("SURGE_ARRIVAL")
                        ? "HUB"
                        : r.eventType().equals("CHARGING_POINT_FAULT") ? "CHARGING_POINT" : "VEHICLE",
                r.targetCode(),
                r.eventType(),
                OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                r.payload() == null ? Map.of() : r.payload());
    }

    @Transactional
    public void delayed(String eventId) {
        var job = db.row("select * from demo_jobs where event_id=? for update", eventId);
        if (!job.get("status").equals("SCHEDULED")
                || time(job.get("scheduled_at"))
                        .isAfter(OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS)))
            return;
        guard(id(job, "operator_id"));
        var result = process(
                id(job, "operator_id"),
                convert(json.read(job.get("request_json").toString(), DemoEventRequest.class)));
        db.jdbc.update(
                "update demo_jobs set status='COMPLETED',processed_at=?,result_json=?::jsonb where"
                        + " event_id=?",
                OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                json.write(result),
                eventId);
    }

    @Transactional
    public void markFailed(String eventId) {
        db.jdbc.update(
                "update demo_jobs set status='FAILED',processed_at=?,result_json=?::jsonb where event_id=?"
                        + " and status='SCHEDULED'",
                OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                json.write(
                        map(
                                "code",
                                "DELAYED_EVENT_FAILED",
                                "message",
                                "Sự kiện bị từ chối; kiểm tra quyền/mode/tài nguyên")),
                eventId);
    }

    @Transactional(readOnly = true)
    public Object status(String eventId) {
        var j = db.row("select * from demo_jobs where event_id=?", eventId);
        return map(
                "eventId",
                eventId,
                "status",
                j.get("status"),
                "scheduledAt",
                time(j.get("scheduled_at")),
                "result",
                j.get("result_json") == null ? null : json.read(j.get("result_json").toString()));
    }

    @Transactional
    public Object process(Long actor, TelemetryRequest r) {
        db.lockNetwork();
        check(
                r.eventId() != null
                        && !r.eventId().isBlank()
                        && r.occurredAt() != null
                        && !r.occurredAt()
                                .isAfter(
                                        OffsetDateTime.now(clock)
                                                .truncatedTo(java.time.temporal.ChronoUnit.MICROS)
                                                .plusSeconds(5)),
                "INVALID_EVENT",
                "Thiếu eventId hoặc thời gian không hợp lệ");
        var old = db.rows("select * from telemetry_events where event_id=?", r.eventId());
        if (!old.isEmpty()) {
            var o = old.getFirst();
            check(
                    o.get("device_type").equals(r.deviceType().name())
                            && o.get("device_code").equals(r.deviceCode())
                            && o.get("event_type").equals(r.eventType())
                            && o.get("source").equals(r.source().name())
                            && json.canonical(json.read(o.get("payload").toString()))
                                    .equals(json.canonical(r.payload())),
                    "EVENT_ID_REUSED",
                    "eventId bị dùng lại");
            return map(
                    "eventId",
                    r.eventId(),
                    "processingStatus",
                    "IGNORED_DUPLICATE",
                    "originalStatus",
                    o.get("processing_status"));
        }
        String table = switch (r.deviceType().name()) {
            case "VEHICLE" -> "vehicles";
            case "CHARGING_POINT" -> "charging_points";
            case "HUB" -> "hubs";
            case "PARKING_SPACE" -> "parking_spaces";
            default -> throw new IllegalArgumentException("Unknown device type");
        };
        var device = db.row(
                "select *"
                        + (table.equals("parking_spaces") ? ",last_updated_at as last_telemetry_at" : "")
                        + " from "
                        + table
                        + " where code=? for update",
                r.deviceCode());
        var last = time(device.get("last_telemetry_at"));
        String status = "APPLIED";
        Object detail = null;
        if ("DECOMMISSIONED".equals(device.get("readiness")))
            status = "REJECTED_INVALID";
        else if (last != null && !r.occurredAt().isAfter(last))
            status = "IGNORED_STALE";
        else if (r.eventType().equals("CABLE_CONNECTED")
                && device.get("held_session_id") != null
                && r.payload().get("sessionId") instanceof Number sid
                && id(device, "held_session_id") != sid.longValue())
            status = "IGNORED_HOLD_PROTECTED";
        else
            switch (r.eventType()) {
                case "STATE_HEARTBEAT" -> {
                    /* Trusted simulator measurement; never overrides domain state/holds. */
                }

                case "VEHICLE_BREAKDOWN", "CHARGING_POINT_FAULT" -> {
                    check(
                            (r.eventType().equals("VEHICLE_BREAKDOWN") && r.deviceType().name().equals("VEHICLE"))
                                    || (r.eventType().equals("CHARGING_POINT_FAULT")
                                            && r.deviceType().name().equals("CHARGING_POINT")),
                            "INVALID_TARGET",
                            "Sai đối tượng sự kiện");
                    detail = incidents.fault(
                            actor,
                            r.deviceType().name(),
                            id(device, "id"),
                            r.payload().getOrDefault("faultCode", r.eventType()).toString(),
                            "CRITICAL",
                            r.payload()
                                    .getOrDefault("faultDescription", "Sự cố " + r.eventType())
                                    .toString());
                }
                case "BATTERY_CRITICAL", "BATTERY_UPDATE" -> {
                    check(
                            r.deviceType().name().equals("VEHICLE")
                                    && r.payload().get("batteryLevel") instanceof Number,
                            "INVALID_BATTERY",
                            "Cần batteryLevel");
                    int battery = ((Number) r.payload().get("batteryLevel")).intValue();
                    check(
                            battery >= 0
                                    && battery <= 100
                                    && (!r.eventType().equals("BATTERY_CRITICAL") || battery < 15),
                            "INVALID_BATTERY",
                            "Pin ngoài miền");
                    db.jdbc.update(
                            "update vehicles set"
                                    + " battery_level=?,needs_charging=? where"
                                    + " id=?",
                            battery,
                            battery < ResourceEligibilityPolicy.AUTO_CHARGE_RETURN_THRESHOLD,
                            device.get("id"));
                    if (device.get("status").equals("Available")
                            && battery < ResourceEligibilityPolicy.MIN_BATTERY_FOR_PICKUP_OR_RESERVE)
                        db.jdbc.update(
                                "update vehicles set status='WaitingForCharge',status_reason='LOW_BATTERY',resource_version=resource_version+1 where"
                                        + " id=?",
                                device.get("id"));
                }
                case "SURGE_ARRIVAL" -> {
                    check(r.deviceType().name().equals("HUB"), "INVALID_TARGET", "SURGE cần Hub");
                    int count = ((Number) r.payload().getOrDefault("count", 1)).intValue();
                    check(count > 0 && count <= 100, "INVALID_DEMAND", "Số nhu cầu từ 1–100");
                    detail = map(
                            "requested",
                            count,
                            "accepted",
                            reservations.createDemoDemand(id(device, "id"), count));
                }
                case "CABLE_CONNECTED" -> {
                    check(
                            r.deviceType().name().equals("CHARGING_POINT")
                                    && r.payload().get("sessionId") instanceof Number,
                            "INVALID_CONNECTION",
                            "Cần sessionId");
                    long sid = ((Number) r.payload().get("sessionId")).longValue();
                    var s = db.row("select * from charging_sessions where id=? for update", sid);
                    check(
                            Objects.equals(s.get("charging_point_id"), device.get("id"))
                                    && Set.of("Scheduled", "Paused").contains(s.get("status"))
                                    && !device.get("status").equals("OutOfService")
                                    && (device.get("held_session_id") == null
                                            || Objects.equals(device.get("held_session_id"), sid))
                                    && !Boolean.TRUE.equals(device.get("cable_connected")),
                            "HOLD_PROTECTED",
                            "Cổng không thuộc phiên hoặc đang bận");
                    check(
                            !time(s.get("scheduled_start_time"))
                                    .isAfter(
                                            OffsetDateTime.now(clock)
                                                    .truncatedTo(java.time.temporal.ChronoUnit.MICROS))
                                    && time(s.get("scheduled_end_time"))
                                            .isAfter(
                                                    OffsetDateTime.now(clock)
                                                            .truncatedTo(java.time.temporal.ChronoUnit.MICROS)),
                            "OUTSIDE_WINDOW",
                            "Ngoài lịch");
                    db.jdbc.update(
                            "update charging_points set"
                                    + " cable_connected=true,connected_vehicle_id=?,held_session_id=?,status='Occupied',port_ready_at=coalesce(port_ready_at,?),resource_version=resource_version+1"
                                    + " where id=?",
                            s.get("vehicle_id"),
                            sid,
                            r.occurredAt(),
                            device.get("id"));
                    var vehicle = db.row("select * from vehicles where id=? for update", s.get("vehicle_id"));
                    boolean activeTripMidCharge = "MANUAL_STUDENT".equals(s.get("request_source"))
                            && db.count("select count(*) from trips where vehicle_id=? and status='Active'", s.get("vehicle_id")) > 0;
                    check(
                            vehicle.get("ownership_type").equals("PRIVATE")
                                    || activeTripMidCharge
                                    || Objects.equals(vehicle.get("current_hub_id"), device.get("hub_id")),
                            "WRONG_HUB",
                            "Xe dùng chung không ở Hub cổng");
                    db.jdbc.update(
                            "update vehicles set"
                                    + " cable_connected=true,current_hub_id=?,"
                                    + " status=case when status='InUse' then 'WaitingForCharge' else status end,"
                                    + " resource_version=resource_version+1"
                                    + " where id=?",
                            device.get("hub_id"),
                            s.get("vehicle_id"));
                }
                case "CABLE_DISCONNECTED" -> {
                    check(
                            r.deviceType().name().equals("CHARGING_POINT"),
                            "INVALID_CONNECTION",
                            "Sự kiện rút cáp chỉ áp dụng cho cổng sạc");
                    checkNoActiveSessionOnPoint(device);
                    check(
                            decimal(device, "current_power_kw").signum() == 0,
                            "POWER_NOT_ZERO",
                            "Chỉ rút cáp khi đã ngắt điện");
                    if (device.get("connected_vehicle_id") != null)
                        db.jdbc.update(
                                "update vehicles set cable_connected=false,"
                                        + " current_hub_id=case when exists (select 1 from trips where vehicle_id=vehicles.id and status='Active') then null"
                                        + " when ownership_type='PRIVATE' and current_parking_space_id is null then null else current_hub_id end,"
                                        + " status=case when status='OutOfService' then status"
                                        + " when exists (select 1 from trips where vehicle_id=vehicles.id and status='Active') then 'InUse'"
                                        + " when status='WaitingForCharge' and battery_level is not null"
                                        + " and battery_level>=25 then 'Available' else status end,"
                                        + " status_reason=case when exists (select 1 from trips where vehicle_id=vehicles.id and status='Active') then 'OK'"
                                        + " when status='WaitingForCharge' and battery_level is not"
                                        + " null and battery_level>=25 then 'OK' else status_reason end,"
                                        + " resource_version=resource_version+1 where id=?",
                                device.get("connected_vehicle_id"));
                    db.jdbc.update(
                            "update charging_points set"
                                    + " cable_connected=false,connected_vehicle_id=null,held_session_id=null,port_ready_at=null,status=case"
                                    + " when status='OutOfService' then status else 'Available'"
                                    + " end,resource_version=resource_version+1 where id=?",
                            device.get("id"));
                    try {
                        charging.recalculateQueue();
                    } catch (Exception ignored) {
                    }
                }
                case "MEASUREMENT" -> {
                    detail = measurement(r, device);
                }
                default -> {
                    status = "REJECTED_INVALID";
                }
            }
        if (status.equals("APPLIED")) {
            verifyInitialMeasurement(r, device);
            boolean bumpVersion = !Set.of("STATE_HEARTBEAT", "BATTERY_UPDATE", "BATTERY_CRITICAL")
                    .contains(r.eventType());
            db.jdbc.update(
                    "update "
                            + table
                            + (table.equals("parking_spaces")
                                    ? " set last_updated_at=?,telemetry_source='" + r.source().name() + "'"
                                    : " set last_telemetry_at=?")
                            + (bumpVersion
                                    ? (table.equals("hubs")
                                            ? ",version=version+1"
                                            : ",resource_version=resource_version+1")
                                    : "")
                            + " where id=?",
                    r.occurredAt(),
                    device.get("id"));
        }
        db.jdbc.update(
                "insert into"
                        + " telemetry_events(event_id,device_type,device_code,event_type,source,occurred_at,processing_status,payload,processed_at)"
                        + " values (?,?,?,?,?,?,?,?::jsonb,?)",
                r.eventId(),
                r.deviceType().name(),
                r.deviceCode(),
                r.eventType(),
                r.source().name(),
                r.occurredAt(),
                status,
                json.write(r.payload()),
                OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        var result = map(
                "eventId",
                r.eventId(),
                "processingStatus",
                status,
                "source",
                r.source().name(),
                "detail",
                detail);
        audit.record(
                actor,
                "TELEMETRY_" + status,
                "UC28",
                r.deviceType().name(),
                device.get("id"),
                r.eventType(),
                null,
                result);
        if (status.equals("APPLIED"))
            audit.notifyAfterCommit("STATE_CHANGED", device.get("id"));
        return result;
    }

    /**
     * Public DB01 service contract; an adapter, never a second telemetry state
     * machine.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public TelemetryResponse processEvent(TelemetryRequest request) {
        String event = request.eventType();
        if (request.payload().get("faultCode") instanceof String fault && !fault.isBlank())
            event = request.deviceType().name().equals("VEHICLE")
                    ? "VEHICLE_BREAKDOWN"
                    : "CHARGING_POINT_FAULT";
        else if (!Set.of(
                "BATTERY_UPDATE",
                "BATTERY_CRITICAL",
                "CABLE_CONNECTED",
                "CABLE_DISCONNECTED",
                "STATE_HEARTBEAT")
                .contains(event))
            event = "MEASUREMENT";
        var values = new LinkedHashMap<>(request.payload());
        values.put("reportedEventType", request.eventType());
        var normalized = new TelemetryRequest(
                request.eventId(),
                request.deviceType().name(),
                request.deviceCode(),
                event,
                request.occurredAt(),
                values,
                request.source());
        var result = (Map<String, Object>) process(null, normalized);
        String processing = result.get("processingStatus").toString();
        String resourceTable = request.deviceType() == TelemetryDeviceType.HUB
                ? "hubs"
                : ResourceAllocationService.table(request.deviceType().name());
        var resource = db.row("select * from " + resourceTable + " where code=?", request.deviceCode());
        return new TelemetryResponse(
                request.eventId(),
                processing,
                request.source().name(),
                result.get("detail"),
                (String) result.get("originalStatus"),
                request.deviceCode(),
                TelemetryDeviceType.valueOf(request.deviceType().name()),
                processing,
                0,
                processing,
                id(
                        resource,
                        request.deviceType() == TelemetryDeviceType.HUB ? "version" : "resource_version"),
                db.now(clock));
    }

    @Transactional
    public TelemetryResponse injectDemoEvent(User operator, DemoEventRequest request) {
        guard(operator == null ? -1 : operator.getId());
        var value = inject(new Actor(operator.getId(), "Operator", operator.getFullName()), request);
        var result = (Map<String, Object>) value;
        String state = result
                .getOrDefault("processingStatus", result.getOrDefault("status", "SCHEDULED"))
                .toString();
        return new TelemetryResponse(
                request.eventId(),
                state,
                "SIMULATED",
                result,
                null,
                request.targetCode(),
                null,
                state,
                request.delaySeconds(),
                state,
                null,
                db.now(clock));
    }

    /**
     * Kept for callers of the former DB01 adapter; delayed events now use durable
     * demo_jobs.
     */
    @Transactional
    public void executeDelayedDemoEvent(Long operatorId, DemoEventRequest request) {
        guard(operatorId);
        delayed(request.eventId());
    }

    private Object measurement(TelemetryRequest r, Map<String, Object> device) {
        var payload = r.payload();
        if (r.deviceType().name().equals("VEHICLE")) {
            if (payload.get("batteryLevel") instanceof Number n) {
                check(
                        n.doubleValue() == n.intValue() && n.intValue() >= 0 && n.intValue() <= 100,
                        "INVALID_BATTERY",
                        "Pin ngoài miền");
                int battery = n.intValue();
                db.jdbc.update(
                        "update vehicles set battery_level=?,needs_charging=?,status=case when"
                                + " status='Available' and ?<? then 'WaitingForCharge' else status end where id=?",
                        battery,
                        battery < ResourceEligibilityPolicy.AUTO_CHARGE_RETURN_THRESHOLD,
                        battery,
                        ResourceEligibilityPolicy.MIN_BATTERY_FOR_PICKUP_OR_RESERVE,
                        device.get("id"));
            }
            // Physical cable identity is owned by the charging-point/session handlers.
            if (payload.containsKey("cableConnected"))
                check(
                        Objects.equals(payload.get("cableConnected"), device.get("cable_connected")),
                        "CONNECTION_REQUIRED",
                        "Đổi cáp cần đúng cổng/phiên");
        } else if (r.deviceType().name().equals("CHARGING_POINT")) {
            if (payload.containsKey("cableConnected"))
                check(
                        Objects.equals(payload.get("cableConnected"), device.get("cable_connected")),
                        "CONNECTION_REQUIRED",
                        "Đổi cáp cần đúng xe/phiên");
            if (payload.get("currentPowerKw") != null) {
                var kw = new java.math.BigDecimal(payload.get("currentPowerKw").toString());
                check(
                        kw.signum() >= 0 && kw.compareTo(decimal(device, "max_power_kw")) <= 0,
                        "INVALID_POWER",
                        "Công suất ngoài miền");
                if (kw.signum() > 0) {
                    check(
                            Boolean.TRUE.equals(device.get("cable_connected"))
                                    && db.count(
                                            "select count(*) from charging_sessions where id=? and status='Active'",
                                            device.get("held_session_id")) == 1,
                            "CONNECTION_REQUIRED",
                            "Chưa có phiên Active đúng cáp");
                }
                db.jdbc.update(
                        "update charging_points set current_power_kw=? where id=?", kw, device.get("id"));
            }
        } else if (r.deviceType().name().equals("PARKING_SPACE") && payload.containsKey("occupied")) {
            boolean occupied = db.count(
                    "select count(*) from vehicles where current_parking_space_id=?",
                    device.get("id")) > 0;
            check(
                    Objects.equals(payload.get("occupied"), occupied),
                    "POSITION_CONFLICT",
                    "Cảm biến không khớp vị trí xe; cần đối soát");
        }
        // Hub telemetry cannot modify configured power limits or heal resource faults.
        return map("measurementAccepted", true);
    }

    private void verifyInitialMeasurement(TelemetryRequest r, Map<String, Object> device) {
        boolean simulatedVerification = r.source().equals(TelemetrySource.SIMULATED)
                && r.eventType().equals("MEASUREMENT") && Boolean.TRUE.equals(r.payload().get("demoVerification"));
        if ((!r.source().equals(TelemetrySource.IOT) && !simulatedVerification)
                || !"NOT_VERIFIED".equals(device.get("readiness"))
                || !"NOT_VERIFIED".equals(device.get("status_reason")))
            return;
        boolean vehicle = r.deviceType() == TelemetryDeviceType.VEHICLE;
        boolean point = r.deviceType() == TelemetryDeviceType.CHARGING_POINT;
        if ((!vehicle && !point)
                || (vehicle && !(r.payload().get("batteryLevel") instanceof Number))
                || (point
                        && (!r.payload().containsKey("currentPowerKw")
                                || !r.payload().containsKey("cableConnected"))))
            return;
        String column = vehicle ? "vehicle_id" : "charging_point_id";
        if (db.count(
                "select count(*) from incidents where "
                        + column
                        + "=? and status in('OPEN','ESCALATED')",
                device.get("id")) > 0)
            return;
        String state = vehicle && ((Number) r.payload().get("batteryLevel")).intValue() < 25
                ? "WaitingForCharge"
                : "Available";
        db.jdbc.update(
                "update "
                        + ResourceAllocationService.table(r.deviceType().name())
                        + " set readiness='VERIFIED',status_reason='OK',status=case when status='OutOfService'"
                        + " then ? else status end where id=?",
                state,
                device.get("id"));
    }

    @Transactional
    public Object verifyDemoResource(Actor actor, com.room209.semh.api.dto.telemetry.DemoVerifyRequest r) {
        guardVerify(actor.id());
        return commands.execute(actor.id(), "DEMO_VERIFY", r.commandId(), r, () -> {
            db.lockNetwork();
            var ref = new com.room209.semh.api.dto.common.ResourceVersionRef(r.resourceType(), r.resourceId(),
                    r.expectedResourceVersion(), r.expectedAllocationVersion());
            var device = allocation.lock(ref);
            check("NOT_VERIFIED".equals(device.get("readiness")), "INVALID_STATE",
                    "Chỉ xác minh tài nguyên mới chưa xác minh");
            check(!r.resourceType().equals("VEHICLE") || r.batteryLevel() != null, "INVALID_BATTERY",
                    "Cần số đo pin của xe");
            var values = switch (r.resourceType()) {
                case "VEHICLE" -> map("batteryLevel", r.batteryLevel(), "demoVerification", true);
                case "CHARGING_POINT" -> map("currentPowerKw", 0, "cableConnected", false, "demoVerification", true);
                case "PARKING_SPACE" -> map("occupied", false, "demoVerification", true);
                default -> throw new IllegalArgumentException("Unsupported resource type");
            };
            if (r.resourceType().equals("PARKING_SPACE"))
                check("Available".equals(device.get("status")), "INVALID_STATE", "Ô đỗ phải trống trước khi xác minh");
            var result = process(actor.id(),
                    new TelemetryRequest("VERIFY-" + java.util.UUID.randomUUID(), r.resourceType(),
                            device.get("code").toString(), "MEASUREMENT",
                            OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS), values));
            if (r.resourceType().equals("PARKING_SPACE"))
                db.jdbc.update("update parking_spaces set readiness='VERIFIED' where id=?", r.resourceId());
            return result;
        });
    }

    @Transactional
    public Object connection(Actor actor, DemoConnectionRequest r) {
        guard(actor.id());
        return commands.execute(
                actor.id(),
                "DEMO_CONNECTION",
                r.commandId(),
                r,
                () -> {
                    db.lockNetwork();
                    for (var ref : r.versions())
                        allocation.lock(ref);
                    var point = db.row("select * from charging_points where id=? for update", r.chargingPointId());
                    Object vehicle;
                    if (r.action().equals("CONNECT")) {
                        check(r.sessionId() != null, "INVALID_CONNECTION", "CONNECT cần sessionId");
                        var session = db.row("select * from charging_sessions where id=?", r.sessionId());
                        check(
                                Objects.equals(session.get("charging_point_id"), r.chargingPointId()),
                                "INVALID_CONNECTION",
                                "Cổng không thuộc phiên");
                        vehicle = session.get("vehicle_id");
                    } else {
                        check(
                                Objects.equals(point.get("held_session_id"), r.sessionId()),
                                "HOLD_PROTECTED",
                                "Phiên không khớp kết nối hiện tại");
                        checkNoActiveSessionOnPoint(point);
                        check(
                                decimal(point, "current_power_kw").signum() == 0,
                                "POWER_NOT_ZERO",
                                "Chỉ rút cáp sau khi ngắt điện");
                        vehicle = point.get("connected_vehicle_id");
                    }
                    check(
                            r.versions().stream()
                                    .anyMatch(v -> v.resourceType().equals("CHARGING_POINT")
                                            && v.resourceId().equals(r.chargingPointId()))
                                    && (vehicle == null
                                            || r.versions().stream()
                                                    .anyMatch(v -> v.resourceType().equals("VEHICLE")
                                                            && v.resourceId().equals(vehicle))),
                            "MISSING_VERSION",
                            "Cần version cổng và xe đang kết nối");
                    var result = process(
                            actor.id(),
                            new TelemetryRequest(
                                    "CONN-" + UUID.randomUUID(),
                                    "CHARGING_POINT",
                                    point.get("code").toString(),
                                    r.action().equals("CONNECT") ? "CABLE_CONNECTED" : "CABLE_DISCONNECTED",
                                    OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                                    r.sessionId() == null ? Map.of() : map("sessionId", r.sessionId())));
                    if (r.action().equals("CONNECT")
                            && db.row("select status from charging_sessions where id=?", r.sessionId())
                                    .get("status")
                                    .equals("Scheduled"))
                        charging.reconcile(r.sessionId());
                    return result;
                });
    }

    @Transactional
    public Object refresh(Actor actor, String commandId) {
        guard(actor.id());
        return commands.execute(
                actor.id(),
                "DEMO_REFRESH",
                commandId,
                map("commandId", commandId),
                () -> {
                    db.lockNetwork();
                    int count = 0;
                    for (var target : List.of(
                            map("type", "HUB", "table", "hubs"),
                            map("type", "VEHICLE", "table", "vehicles"),
                            map("type", "CHARGING_POINT", "table", "charging_points"),
                            map("type", "PARKING_SPACE", "table", "parking_spaces"))) {
                        String table = target.get("table").toString();
                        for (var device : db.rows(
                                "select code from "
                                        + table
                                        + " where "
                                        + (table.equals("hubs")
                                                ? "operational_status='ACTIVE'"
                                                : "readiness='VERIFIED'")
                                        + " order by id")) {
                            process(
                                    actor.id(),
                                    new TelemetryRequest(
                                            "HB-" + UUID.randomUUID(),
                                            target.get("type").toString(),
                                            device.get("code").toString(),
                                            "STATE_HEARTBEAT",
                                            OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                                            Map.of()));
                            count++;
                        }
                    }
                    return map("source", "SIMULATED", "measurements", count);
                });
    }

    private final java.util.concurrent.atomic.AtomicBoolean autoHeartbeatEnabled = new java.util.concurrent.atomic.AtomicBoolean(
            false);
    private final java.util.concurrent.atomic.AtomicInteger autoHeartbeatCount = new java.util.concurrent.atomic.AtomicInteger(
            0);
    private volatile Long heartbeatOperatorId = null;
    private volatile OffsetDateTime lastHeartbeatAt = null;

    public Map<String, Object> getHeartbeatStatus() {
        return Map.of(
                "enabled", autoHeartbeatEnabled.get(),
                "count", autoHeartbeatCount.get(),
                "lastPulseAt", lastHeartbeatAt == null ? "" : lastHeartbeatAt.toString());
    }

    @Transactional
    public Map<String, Object> setHeartbeatEnabled(Actor actor, boolean enabled) {
        guard(actor.id());
        if (enabled) {
            heartbeatOperatorId = actor.id();
            autoHeartbeatEnabled.set(true);
            refresh(actor, UUID.randomUUID().toString());
            autoHeartbeatCount.incrementAndGet();
            lastHeartbeatAt = OffsetDateTime.now(clock);
        } else {
            autoHeartbeatEnabled.set(false);
            heartbeatOperatorId = null;
        }
        return getHeartbeatStatus();
    }

    @Transactional
    @org.springframework.scheduling.annotation.Scheduled(fixedRate = 60000)
    public void scheduledAutoHeartbeat() {
        if (!autoHeartbeatEnabled.get() || heartbeatOperatorId == null)
            return;
        try {
            Actor actor = new Actor(heartbeatOperatorId, "Operator", "Scheduled Heartbeat");
            refresh(actor, UUID.randomUUID().toString());
            autoHeartbeatCount.incrementAndGet();
            lastHeartbeatAt = OffsetDateTime.now(clock);
        } catch (Exception ignored) {
        }
    }
}
