package com.room209.semh.service;

import static com.room209.semh.common.Db.*;

import com.room209.semh.api.dto.charging.*;
import com.room209.semh.api.dto.common.*;
import com.room209.semh.common.*;
import com.room209.semh.domain.policy.*;
import com.room209.semh.security.CurrentUser.Actor;
import java.math.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class ChargingService {
        private final Db db;
        private final Clock clock;
        private final ResourceAllocationService allocation;
        private final CommandService commands;
        private final AuditService audit;
        private final Duration freshness;

        public ChargingService(
                        Db db,
                        Clock clock,
                        ResourceAllocationService allocation,
                        CommandService commands,
                        AuditService audit,
                        @Value("${semh.freshness:PT10M}") Duration freshness) {
                this.db = db;
                this.clock = clock;
                this.allocation = allocation;
                this.commands = commands;
                this.audit = audit;
                this.freshness = freshness;
        }

        public Map<String, Object> get(long id) {
                return Views.session(
                                db.row(
                                                "select s.*,v.code vehicle_code,vt.name vehicle_model,v.battery_level current_battery_level,h.code hub_code,h.name hub_name,p.code point_code,p.cable_connected,p.current_power_kw from charging_sessions s join vehicles v on v.id=s.vehicle_id left join vehicle_types vt on vt.id=v.vehicle_type_id join hubs h on h.id=s.hub_id left join charging_points p on p.id=s.charging_point_id where s.id=?",
                                                id));
        }

        @Transactional(readOnly = true)
        public Object list(Long hub, String status, int page, int size) {
                return PageResponse.of(
                                db
                                                .rows(
                                                                "select s.*,v.code vehicle_code,vt.name vehicle_model,v.battery_level current_battery_level,h.code hub_code,h.name hub_name,p.code point_code,p.cable_connected,p.current_power_kw from charging_sessions s join vehicles v on v.id=s.vehicle_id left join vehicle_types vt on vt.id=v.vehicle_type_id join hubs h on h.id=s.hub_id left join charging_points p on p.id=s.charging_point_id where (?::bigint is null or s.hub_id=?) and"
                                                                                + " (?::varchar is null or s.status=?) order by case s.status when 'PendingApproval' then 0 when 'Queued' then 1 when 'Scheduled' then 2 when 'Active' then 3 else 4 end, s.priority_score desc,s.queued_at,s.id",
                                                                hub,
                                                                hub,
                                                                status,
                                                                status)
                                                .stream()
                                                .map(Views::session)
                                                .toList(),
                                page,
                                size);
        }

        @Transactional
        public Object request(Actor actor, ChargingRequest request) {
                check(
                                java.util.Set.of("Student", "PrivateEVOwner").contains(actor.role()),
                                "NOT_OWNER",
                                "Chỉ Student/chủ xe được yêu cầu sạc");
                return commands.execute(
                                actor.id(),
                                "CHARGING_REQUEST",
                                request.commandId(),
                                request,
                                () -> {
                                        db.lockNetwork();
                                        var v = db.row("select * from vehicles where id=? for update",
                                                        request.vehicleId());
                                        boolean hasActiveTrip = db.count(
                                                        "select count(*) from trips where user_id=? and vehicle_id=? and status='Active'",
                                                        actor.id(),
                                                        request.vehicleId()) > 0;
                                        check(
                                                        "SHARED".equals(v.get("ownership_type")) && hasActiveTrip,
                                                        "ACTIVE_TRIP_REQUIRED",
                                                        "Bạn chỉ được yêu cầu sạc khi đang trực tiếp giữ xe trong chuyến đi đang hoạt động.");
                                        var hub = db.row("select * from hubs where id=? for share", request.hubId());
                                        check(
                                                        "ACTIVE".equals(hub.get("operational_status")),
                                                        "HUB_UNAVAILABLE",
                                                        "Trạm Hub đích hiện không hoạt động.");
                                        check(
                                                        "VERIFIED".equals(v.get("readiness"))
                                                                        && !"OutOfService".equals(v.get("status"))
                                                                        && !Boolean.TRUE.equals(
                                                                                        v.get("cable_connected")),
                                                        "VEHICLE_UNAVAILABLE",
                                                        "Phương tiện chưa sẵn sàng hoặc đang kết nối cáp sạc.");
                                        var existing = db.rows(
                                                        "select id from charging_sessions where vehicle_id=? and status in"
                                                                        + " ('Queued','Scheduled','Active','Paused') order by id",
                                                        request.vehicleId());
                                        if (!existing.isEmpty())
                                                return get(id(existing.getFirst(), "id"));
                                        long id = db.jdbc.queryForObject(
                                                        "insert into"
                                                                        + " charging_sessions(code,vehicle_id,user_id,hub_id,request_source,battery_at_request,urgency_factor,queued_at)"
                                                                        + " values (?,?,?,?,'MANUAL_STUDENT',?,?,?) returning id",
                                                        Long.class,
                                                        "CS-" + UUID.randomUUID().toString().substring(0, 20),
                                                        request.vehicleId(),
                                                        actor.id(),
                                                        request.hubId(),
                                                        v.get("battery_level"),
                                                        request.urgencyFactor(),
                                                        OffsetDateTime.now(clock).truncatedTo(
                                                                        java.time.temporal.ChronoUnit.MICROS));
                                        if (v.get("battery_level") == null)
                                                audit.record(
                                                                actor.id(),
                                                                "BATTERY_UNKNOWN",
                                                                "UC19",
                                                                "VEHICLE",
                                                                v.get("id"),
                                                                "Queued with lowest priority until valid telemetry",
                                                                null,
                                                                null);
                                        audit.record(actor.id(), "REQUEST_CHARGING", "UC10", "SESSION", id, null, null,
                                                        get(id));
                                        recalculateQueue();
                                        return get(id);
                                });
        }

        @Transactional
        public Object operate(Actor actor, long id, String action, ChargingOperationRequest r) {
                return commands.execute(
                                actor.id(),
                                "CHARGE_" + action,
                                r.commandId(),
                                map("sessionId", id, "request", r),
                                () -> {
                                        db.lockNetwork();
                                        var s = db.row("select * from charging_sessions where id=? for update", id);
                                        version(s, "version", r.expectedVersion());
                                        if (r.versions() != null)
                                                for (var ref : r.versions())
                                                        allocation.lock(ref);
                                        var before = get(id);
                                        var now = OffsetDateTime.now(clock)
                                                        .truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                                        switch (action) {
                                                case "approve" -> {
                                                        check("PendingApproval".equals(s.get("status")),
                                                                        "INVALID_STATE",
                                                                        "Chỉ phê duyệt phiên ở trạng thái PendingApproval");
                                                        String reason = r.reason() != null && !r.reason().isBlank()
                                                                        ? r.reason()
                                                                        : "Điều hành viên phê duyệt xe pin yếu vào hàng đợi sạc";
                                                        db.jdbc.update("update charging_sessions set status='Queued',queued_at=?,version=version+1 where id=?",
                                                                        now, id);
                                                        recalculateQueue();
                                                }
                                                case "reject" -> {
                                                        check("PendingApproval".equals(s.get("status")),
                                                                        "INVALID_STATE",
                                                                        "Chỉ từ chối phiên ở trạng thái PendingApproval");
                                                        String reason = r.reason() != null && !r.reason().isBlank()
                                                                        ? r.reason()
                                                                        : "Điều hành viên từ chối yêu cầu sạc";
                                                        db.jdbc.update("update charging_sessions set status='Cancelled',version=version+1 where id=?",
                                                                        id);
                                                }
                                                case "override" -> {
                                                        check(
                                                                        r.reason() != null && !r.reason().isBlank(),
                                                                        "REASON_REQUIRED",
                                                                        "Cần lý do override");
                                                        check(
                                                                        Set.of("Queued", "Scheduled")
                                                                                        .contains(s.get("status")),
                                                                        "INVALID_STATE",
                                                                        "Chỉ sửa ưu tiên trước khi sạc");
                                                        check(
                                                                        r.overrideExpiresAt() != null
                                                                                        && r.overrideExpiresAt()
                                                                                                        .isAfter(now)
                                                                                        && !r.overrideExpiresAt()
                                                                                                        .isAfter(now.plusHours(
                                                                                                                        8)),
                                                                        "INVALID_OVERRIDE_EXPIRY",
                                                                        "Hiệu lực override tối đa 8 giờ");
                                                        db.jdbc.update(
                                                                        "update charging_sessions set"
                                                                                        + " is_emergency_override=?,manual_override_rank=?,override_reason=?,override_expires_at=?,version=version+1"
                                                                                        + " where id=?",
                                                                        r.emergencyOverride(),
                                                                        r.manualOverrideRank(),
                                                                        r.reason(),
                                                                        r.overrideExpiresAt(),
                                                                        id);
                                                }
                                                case "pause" -> {
                                                        check(
                                                                        r.reason() != null && !r.reason().isBlank(),
                                                                        "REASON_REQUIRED",
                                                                        "Cần lý do tạm dừng");
                                                        check(s.get("status").equals("Active"), "INVALID_STATE",
                                                                        "Phiên chưa Active");
                                                        setIdle(s);
                                                        db.jdbc.update(
                                                                        "update charging_sessions set status='Paused',paused_at=?,version=version+1 where"
                                                                                        + " id=?",
                                                                        now,
                                                                        id);
                                                }
                                                case "resume" -> {
                                                        check(s.get("status").equals("Paused"), "INVALID_STATE",
                                                                        "Phiên chưa Paused");
                                                        requireVersions(r, s);
                                                        start(s);
                                                }
                                                case "stop" -> {
                                                        check(
                                                                        r.reason() != null && !r.reason().isBlank(),
                                                                        "REASON_REQUIRED", "Cần lý do dừng");
                                                        check(
                                                                        Set.of("Active", "Paused")
                                                                                        .contains(s.get("status")),
                                                                        "INVALID_STATE",
                                                                        "Phiên không hoạt động");
                                                        end(s, "Completed", r.reason());
                                                }
                                                default ->
                                                        throw new IllegalArgumentException("Unknown charging action");
                                        }
                                        var result = get(id);
                                        audit.record(
                                                        actor.id(),
                                                        "CHARGE_" + action.toUpperCase(),
                                                        "UC20",
                                                        "SESSION",
                                                        id,
                                                        r.reason(),
                                                        before,
                                                        result);
                                        audit.notifyAfterCommit("CHARGING_CHANGED", id);
                                        return result;
                                });
        }

        private void requireVersions(ChargingOperationRequest r, Map<String, Object> s) {
                check(
                                r.versions() != null
                                                && r.versions().stream()
                                                                .anyMatch(v -> v.resourceType().equals("VEHICLE")
                                                                                && v.resourceId().equals(
                                                                                                s.get("vehicle_id")))
                                                && r.versions().stream()
                                                                .anyMatch(v -> v.resourceType().equals("CHARGING_POINT")
                                                                                && v.resourceId().equals(s.get(
                                                                                                "charging_point_id"))),
                                "MISSING_VERSION",
                                "Resume cần version xe và cổng");
        }

        private Object vehicleConnector(Object vehicleId) {
                return db.row(
                                "select vt.supported_connector from vehicles v join vehicle_types vt on vt.id=v.vehicle_type_id where v.id=?",
                                vehicleId)
                                .get("supported_connector");
        }

        private BigDecimal power(Map<String, Object> s, Map<String, Object> point) {
                var vt = db.row(
                                "select vt.max_charging_power_kw from vehicles v join vehicle_types vt on vt.id=v.vehicle_type_id where v.id=?",
                                s.get("vehicle_id"));
                return decimal(vt, "max_charging_power_kw").min(decimal(point, "max_power_kw"));
        }

        private boolean windowPower(
                        long hub, OffsetDateTime start, OffsetDateTime end, BigDecimal extra, long exclude) {
                var hubRow = db.row("select max_power_limit_kw from hubs where id=? for share", hub);
                BigDecimal limit = decimal(hubRow, "max_power_limit_kw");
                if (extra.compareTo(limit) > 0) {
                        return false;
                }
                var overlapping = db.rows(
                                "select s.scheduled_start_time, s.scheduled_end_time,"
                                                + " least(vt.max_charging_power_kw, cp.max_power_kw) as session_power_kw"
                                                + " from charging_sessions s"
                                                + " join vehicles v on v.id=s.vehicle_id"
                                                + " join vehicle_types vt on vt.id=v.vehicle_type_id"
                                                + " join charging_points cp on cp.id=s.charging_point_id"
                                                + " where s.hub_id=? and s.id<>?"
                                                + " and s.status in ('Scheduled','Active','Paused')"
                                                + " and s.scheduled_start_time < ? and s.scheduled_end_time > ?",
                                hub,
                                exclude,
                                end,
                                start);
                if (overlapping.isEmpty()) {
                        return true;
                }
                List<OffsetDateTime> checkPoints = new ArrayList<>();
                checkPoints.add(start);
                for (var row : overlapping) {
                        OffsetDateTime sStart = time(row.get("scheduled_start_time"));
                        if (sStart.isAfter(start) && sStart.isBefore(end)) {
                                checkPoints.add(sStart);
                        }
                }
                for (OffsetDateTime t : checkPoints) {
                        BigDecimal concurrent = extra;
                        for (var row : overlapping) {
                                OffsetDateTime sStart = time(row.get("scheduled_start_time"));
                                OffsetDateTime sEnd = time(row.get("scheduled_end_time"));
                                if (!sStart.isAfter(t) && sEnd.isAfter(t)) {
                                        concurrent = concurrent.add(decimal(row, "session_power_kw"));
                                }
                        }
                        if (concurrent.compareTo(limit) > 0) {
                                return false;
                        }
                }
                return true;
        }

        /**
         * Luồng nền định kỳ dò tất cả xe đang đỗ trong các Hub đang hoạt động:
         * Nếu xe chưa thỏa yêu cầu pin (< 25% hoặc needs_charging = true) và chưa có
         * phiên sạc mở,
         * tự động tạo yêu cầu sạc (AUTO_HUB_SCAN -> Queued) và lập lịch phân bổ cổng
         * sạc (Queued -> Scheduled).
         */
        @Transactional
        public int scanHubsForCharging() {
                db.lockNetwork();
                var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                var candidates = db.rows(
                                "select v.* from vehicles v join hubs h on h.id=v.current_hub_id"
                                                + " where h.operational_status='ACTIVE'"
                                                + " and v.ownership_type='SHARED'"
                                                + " and v.current_hub_id is not null"
                                                + " and v.readiness='VERIFIED'"
                                                + " and v.status in ('Available','WaitingForCharge')"
                                                + " and v.active_hold_id is null"
                                                + " and not v.cable_connected"
                                                + " and v.battery_level is not null"
                                                + " and (v.battery_level < 80 or v.needs_charging = true)"
                                                + " and v.last_telemetry_at is not null"
                                                + " and exists (select 1 from charging_points cp where cp.hub_id=v.current_hub_id"
                                                + " and cp.readiness='VERIFIED' and cp.status<>'OutOfService')"
                                                + " and not exists (select 1 from charging_sessions s where s.vehicle_id=v.id"
                                                + " and s.status in ('PendingApproval','Queued','Scheduled','Active','Paused'))"
                                                + " and not exists (select 1 from incidents i where i.vehicle_id=v.id"
                                                + " and i.status in ('OPEN','ESCALATED'))"
                                                + " order by v.battery_level asc, v.id asc for update of v");
                int enqueued = 0;
                for (var v : candidates) {
                        if (time(v.get("last_telemetry_at")).plus(freshness).isBefore(now))
                                continue;
                        int battery = ((Number) v.get("battery_level")).intValue();
                        if ("Available".equals(v.get("status"))) {
                                db.jdbc.update(
                                                "update vehicles set status='WaitingForCharge',status_reason='LOW_BATTERY',resource_version=resource_version+1 where id=?",
                                                v.get("id"));
                        }
                        BigDecimal urgency = battery <= 15 ? new BigDecimal("0.80") : new BigDecimal("0.40");
                        long sid = db.jdbc.queryForObject(
                                        "insert into"
                                                        + " charging_sessions(code,vehicle_id,user_id,hub_id,status,request_source,battery_at_request,urgency_factor,queued_at)"
                                                        + " values (?,?,?,?,'PendingApproval','AUTO_HUB_SCAN',?,?,?) returning id",
                                        Long.class,
                                        "CS-" + UUID.randomUUID().toString().substring(0, 20),
                                        v.get("id"),
                                        v.get("owner_user_id"),
                                        v.get("current_hub_id"),
                                        battery,
                                        urgency,
                                        now);
                        audit.record(
                                        null,
                                        "AUTO_HUB_SCAN",
                                        "UC10",
                                        "SESSION",
                                        sid,
                                        "Phát hiện xe pin yếu (" + battery
                                                        + "%) tại Hub; tạo yêu cầu sạc chờ Operator phê duyệt (PendingApproval)",
                                        null,
                                        get(sid));
                        enqueued++;
                }
                if (db.count("select count(*) from charging_sessions where status='Queued'") > 0) {
                        recalculateQueue();
                }
                return enqueued;
        }

        @Transactional
        public void recalculateQueue() {
                db.lockNetwork();
                var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                db.jdbc.update(
                                "update charging_sessions set"
                                                + " is_emergency_override=false,manual_override_rank=null,override_expires_at=null,version=version+1"
                                                + " where override_expires_at<=? and (is_emergency_override or manual_override_rank is"
                                                + " not null)",
                                now);
                pullForwardScheduledSessions(now);
                var config = db.row("select * from system_configs where id=1 for share");
                var queue = db.rows(
                                "select s.*,v.battery_level from charging_sessions s join vehicles v on"
                                                + " v.id=s.vehicle_id where s.status='Queued' order by s.id");
                var priorities = new HashMap<Long, ChargingPriorityPolicy.Priority>();
                for (var s : queue) {
                        boolean active = s.get("override_expires_at") != null
                                        && time(s.get("override_expires_at")).isAfter(now);
                        var p = ChargingPriorityPolicy.calculate(
                                        (Integer) s.get("battery_level"),
                                        active && Boolean.TRUE.equals(s.get("is_emergency_override")),
                                        active ? (Integer) s.get("manual_override_rank") : null,
                                        time(s.get("queued_at")),
                                        now,
                                        id(s, "id"),
                                        decimal(s, "urgency_factor"),
                                        decimal(config, "battery_weight"),
                                        decimal(config, "urgency_weight"),
                                        decimal(config, "waiting_weight"));
                        priorities.put(id(s, "id"), p);
                        db.jdbc.update(
                                        "update charging_sessions set priority_score=? where id=?",
                                        p.score(),
                                        s.get("id"));
                }
                queue.sort((a, c) -> ChargingPriorityPolicy.ORDER.compare(
                                priorities.get(id(a, "id")), priorities.get(id(c, "id"))));
                for (var s : queue) {
                        if (s.get("battery_level") == null)
                                continue;
                        var v = db.row("select * from vehicles where id=? for update", s.get("vehicle_id"));
                        if (!eligible(v, s, now))
                                continue;
                        Object supportedConnector = vehicleConnector(v.get("id"));
                        boolean done = false;
                        for (int step = 0; step < 32 && !done; step++) {
                                var start = now.plusMinutes(step * 15L);
                                var end = start.plusMinutes(30);
                                for (var p : db.rows(
                                                "select * from charging_points where hub_id=? and readiness='VERIFIED' and"
                                                                + " status<>'OutOfService' order by id",
                                                s.get("hub_id"))) {
                                        if (!Objects.equals(supportedConnector, p.get("connector_type")))
                                                continue;
                                        if (p.get("last_telemetry_at") == null
                                                        || time(p.get("last_telemetry_at")).plus(freshness)
                                                                        .isBefore(now))
                                                continue;
                                        if (step == 0
                                                        && (Boolean.TRUE.equals(p.get("cable_connected"))
                                                                        || !p.get("status").equals("Available")))
                                                continue;
                                        if (allocation.overlap("CHARGING_POINT", id(p, "id"), start, end, null)
                                                        || allocation.overlap("VEHICLE", id(v, "id"), start, end, null)
                                                        || !windowPower(id(s, "hub_id"), start, end, power(s, p), id(s, "id")))
                                                continue;
                                        schedule(s, p, start, end);
                                        done = true;
                                        break;
                                }
                        }
                }
        }

        private boolean eligible(Map<String, Object> v, Map<String, Object> s, OffsetDateTime now) {
                boolean manualMidTrip = "MANUAL_STUDENT".equals(s.get("request_source"));
                boolean validMidTrip = manualMidTrip
                                && "SHARED".equals(v.get("ownership_type"))
                                && db.count(
                                                "select count(*) from trips where vehicle_id=? and user_id=? and status='Active'",
                                                v.get("id"),
                                                s.get("user_id")) > 0;
                return v.get("readiness").equals("VERIFIED")
                                && (Set.of("Available", "WaitingForCharge").contains(v.get("status"))
                                                || (validMidTrip && "InUse".equals(v.get("status"))))
                                && (!manualMidTrip || validMidTrip)
                                && v.get("active_hold_id") == null
                                && !Boolean.TRUE.equals(v.get("cable_connected"))
                                && v.get("last_telemetry_at") != null
                                && !time(v.get("last_telemetry_at")).plus(freshness).isBefore(now)
                                && db.count(
                                                "select count(*) from incidents where vehicle_id=? and status"
                                                                + " in('OPEN','ESCALATED')",
                                                v.get("id")) == 0;
        }

        private void schedule(
                        Map<String, Object> s, Map<String, Object> point, OffsetDateTime start, OffsetDateTime end) {
                long sid = id(s, "id"), owner = s.get("user_id") == null ? systemActor() : id(s, "user_id");
                long aid = allocation.allocate(
                                allocation.current("CHARGING_POINT", id(point, "id")),
                                owner,
                                "UC20",
                                sid,
                                start,
                                end,
                                null);
                allocation.allocate(
                                allocation.current("VEHICLE", id(s, "vehicle_id")), owner, "UC20", sid, start, end,
                                null);
                db.jdbc.update(
                                "update charging_sessions set"
                                                + " status='Scheduled',charging_point_id=?,allocation_id=?,scheduled_start_time=?,scheduled_end_time=?,connection_deadline=null,scheduling_config_version=(select"
                                                + " config_version from system_configs where id=1),version=version+1 where id=?",
                                point.get("id"),
                                aid,
                                start,
                                end,
                                sid);
                audit.record(null, "SCHEDULE", "UC20", "SESSION", sid, null, null, get(sid));
        }

        public long systemActor() {
                return id(
                                db.row(
                                                "select id from users where role='Operator' and status='Active' order by id limit 1"),
                                "id");
        }

        @Transactional
        public void reconcile(long id) {
                db.lockNetwork();
                var s = db.row("select * from charging_sessions where id=? for update", id);
                var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                if (!Set.of("Scheduled", "Active", "Paused").contains(s.get("status")))
                        return;
                if (Set.of("Active", "Paused").contains(s.get("status"))) {
                        var vehicle = db.row("select battery_level from vehicles where id=?", s.get("vehicle_id"));
                        if (vehicle.get("battery_level") instanceof Number n && n.intValue() >= 100) {
                                end(s, "Completed", "BATTERY_TARGET_REACHED");
                                return;
                        }
                }
                if (!time(s.get("scheduled_end_time")).isAfter(now)) {
                        String reason = "TIME_WINDOW_ENDED";
                        if (s.get("status").equals("Scheduled")) {
                                var port = db.row(
                                                "select * from charging_points where id=? for update",
                                                s.get("charging_point_id"));
                                reason = Objects.equals(port.get("held_session_id"), s.get("id"))
                                                && port.get("port_ready_at") != null
                                                && !port.get("status").equals("OutOfService")
                                                                ? "NO_SHOW"
                                                                : "PORT_UNAVAILABLE";
                        }
                        end(s, s.get("status").equals("Scheduled") ? "Expired" : "Completed", reason);
                        return;
                }
                if (!s.get("status").equals("Scheduled") || time(s.get("scheduled_start_time")).isAfter(now))
                        return;
                var p = db.row("select * from charging_points where id=? for update", s.get("charging_point_id"));
                if (!Objects.equals(p.get("held_session_id"), s.get("id"))
                                && (!p.get("status").equals("Available")
                                                || Boolean.TRUE.equals(p.get("cable_connected")))) {
                        Object supportedConnector = vehicleConnector(s.get("vehicle_id"));
                        for (var candidate : db.rows(
                                        "select * from charging_points where hub_id=? and"
                                                        + " status='Available' and readiness='VERIFIED' and not"
                                                        + " cable_connected and held_session_id is null order by id for update",
                                        s.get("hub_id"))) {
                                if (!Objects.equals(supportedConnector, candidate.get("connector_type"))
                                                || candidate.get("last_telemetry_at") == null
                                                || time(candidate.get("last_telemetry_at")).plus(freshness)
                                                                .isBefore(now)
                                                || allocation.overlap(
                                                                "CHARGING_POINT",
                                                                id(candidate, "id"),
                                                                now,
                                                                time(s.get("scheduled_end_time")),
                                                                null)
                                                || !windowPower(
                                                                id(s, "hub_id"),
                                                                now,
                                                                time(s.get("scheduled_end_time")),
                                                                power(s, candidate),
                                                                id(s, "id")))
                                        continue;
                                var oldAllocation = db.row("select * from resource_allocations where id=?",
                                                s.get("allocation_id"));
                                allocation.finish(id(oldAllocation, "id"), id(oldAllocation, "owner_user_id"),
                                                "RELEASED");
                                long aid = allocation.allocate(
                                                allocation.current("CHARGING_POINT", id(candidate, "id")),
                                                id(oldAllocation, "owner_user_id"),
                                                "UC20",
                                                id(s, "id"),
                                                now,
                                                time(s.get("scheduled_end_time")),
                                                null);
                                db.jdbc.update(
                                                "update charging_sessions set"
                                                                + " charging_point_id=?,allocation_id=?,connection_deadline=null,version=version+1"
                                                                + " where id=?",
                                                candidate.get("id"),
                                                aid,
                                                id(s, "id"));
                                audit.record(
                                                null,
                                                "EQUIVALENT_PORT",
                                                "UC20",
                                                "SESSION",
                                                id(s, "id"),
                                                "Original port unavailable",
                                                map("pointId", p.get("id")),
                                                map("pointId", candidate.get("id")));
                                audit.notifyAfterCommit("CHARGING_PORT_CHANGED", s.get("id"));
                                s = db.row("select * from charging_sessions where id=?", id);
                                p = db.row("select * from charging_points where id=? for update", candidate.get("id"));
                                break;
                        }
                }
                if (p.get("status").equals("Available")
                                && p.get("held_session_id") == null
                                && !Boolean.TRUE.equals(p.get("cable_connected"))) {
                        db.jdbc.update(
                                        "update charging_points set"
                                                        + " status='Reserved',held_session_id=?,port_ready_at=?,resource_version=resource_version+1"
                                                        + " where id=?",
                                        id,
                                        now,
                                        p.get("id"));
                        p = db.row("select * from charging_points where id=?", p.get("id"));
                }
                if (Objects.equals(p.get("held_session_id"), id) && !p.get("status").equals("OutOfService")) {
                        var ready = time(p.get("port_ready_at"));
                        var deadline = time(s.get("connection_deadline"));
                        if (ready != null && deadline == null) {
                                int grace = ((Number) db.row(
                                                "select grace_period_minutes from system_configs where id=1 for share")
                                                .get("grace_period_minutes"))
                                                .intValue();
                                deadline = ready.plusMinutes(grace);
                                var end = time(s.get("scheduled_end_time"));
                                if (deadline.isAfter(end))
                                        deadline = end;
                                db.jdbc.update(
                                                "update charging_sessions set connection_deadline=?,version=version+1 where id=?",
                                                deadline,
                                                id);
                                s = db.row("select * from charging_sessions where id=?", id);
                        }
                        if (deadline != null
                                        && !Boolean.TRUE.equals(p.get("cable_connected"))
                                        && !deadline.isAfter(now)) {
                                end(s, "Expired", "NO_SHOW");
                                return;
                        }
                        if (Boolean.TRUE.equals(p.get("cable_connected"))
                                        && Objects.equals(p.get("connected_vehicle_id"), s.get("vehicle_id")))
                                start(s);
                }
        }

        @Transactional(propagation = Propagation.MANDATORY)
        public void start(Map<String, Object> s) {
                var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                check(
                                Set.of("Scheduled", "Paused").contains(s.get("status")),
                                "INVALID_STATE",
                                "Không thể bắt đầu phiên");
                check(
                                !time(s.get("scheduled_start_time")).isAfter(now)
                                                && time(s.get("scheduled_end_time")).isAfter(now),
                                "OUTSIDE_WINDOW",
                                "Ngoài lịch sạc");
                var p = db.row("select * from charging_points where id=? for update", s.get("charging_point_id"));
                var v = db.row("select * from vehicles where id=? for update", s.get("vehicle_id"));
                ResourceEligibilityPolicy.ready(p, now, freshness);
                ResourceEligibilityPolicy.ready(v, now, freshness);
                boolean manualMidTrip = "MANUAL_STUDENT".equals(s.get("request_source"));
                boolean activeMidTrip = manualMidTrip
                                && "SHARED".equals(v.get("ownership_type"))
                                && db.count(
                                                "select count(*) from trips where vehicle_id=? and user_id=? and status='Active'",
                                                v.get("id"),
                                                s.get("user_id")) > 0;
                check(
                                !manualMidTrip || activeMidTrip,
                                "ACTIVE_TRIP_REQUIRED",
                                "Chuyến đi của sinh viên yêu cầu sạc phải đang hoạt động");
                check(
                                v.get("battery_level") != null
                                                && v.get("active_hold_id") == null
                                                && (!v.get("status").equals("InUse") || activeMidTrip)
                                                && Objects.equals(v.get("current_hub_id"), s.get("hub_id")),
                                "VEHICLE_UNAVAILABLE",
                                "Xe chưa đủ điều kiện");
                check(
                                Boolean.TRUE.equals(p.get("cable_connected"))
                                                && Objects.equals(p.get("connected_vehicle_id"), v.get("id"))
                                                && Objects.equals(p.get("held_session_id"), s.get("id")),
                                "CONNECTION_REQUIRED",
                                "Cần đúng xe/cáp/quyền giữ");
                check(
                                db.count(
                                                "select count(*) from incidents where (vehicle_id=? or charging_point_id=?) and"
                                                                + " status in('OPEN','ESCALATED')",
                                                v.get("id"),
                                                p.get("id")) == 0,
                                "INCIDENT_BLOCKED",
                                "Tài nguyên có sự cố");
                var hub = db.row("select * from hubs where id=? for update", s.get("hub_id"));
                check(hub.get("operational_status").equals("ACTIVE"), "HUB_UNAVAILABLE", "Hub ngừng hoạt động");
                check(
                                !allocation.overlap(
                                                "CHARGING_POINT",
                                                id(p, "id"),
                                                now,
                                                time(s.get("scheduled_end_time")),
                                                (Long) s.get("allocation_id")),
                                "ALLOCATION_CONFLICT",
                                "Cổng có lịch xung đột");
                BigDecimal sessionPower = power(s, p);
                BigDecimal activeOtherPower = db.rows(
                                "select current_power_kw from charging_points where hub_id=? and id<>? for update",
                                s.get("hub_id"),
                                p.get("id"))
                                .stream()
                                .map(row -> decimal(row, "current_power_kw"))
                                .reduce(BigDecimal.ZERO, BigDecimal::add);
                BigDecimal maxPowerLimit = decimal(hub, "max_power_limit_kw");
                check(
                                sessionPower.signum() > 0
                                                && activeOtherPower.add(sessionPower).compareTo(maxPowerLimit) <= 0,
                                "POWER_LIMIT",
                                "Công suất sạc vượt giới hạn tối đa của Hub");
                db.jdbc.update(
                                "update charging_points set"
                                                + " status='Occupied',current_power_kw=?,resource_version=resource_version+1 where"
                                                + " id=?",
                                sessionPower,
                                p.get("id"));
                db.jdbc.update(
                                "update vehicles set"
                                                + " status='Charging',cable_connected=true,resource_version=resource_version+1 where"
                                                + " id=?",
                                v.get("id"));
                db.jdbc.update(
                                "update charging_sessions set"
                                                + " status='Active',actual_started_at=coalesce(actual_started_at,?),paused_at=null,version=version+1"
                                                + " where id=?",
                                now,
                                s.get("id"));
        }

        private void setIdle(Map<String, Object> s) {
                var p = db.row("select * from charging_points where id=? for update", s.get("charging_point_id"));
                if (Objects.equals(p.get("held_session_id"), s.get("id")))
                        db.jdbc.update(
                                        "update charging_points set current_power_kw=0,status=case when status='OutOfService'"
                                                        + " then status when cable_connected then 'Occupied' else 'Reserved'"
                                                        + " end,resource_version=resource_version+1 where id=?",
                                        p.get("id"));
                db.jdbc.update(
                                "update vehicles set status=case when status='OutOfService' then status else"
                                                + " 'WaitingForCharge' end,resource_version=resource_version+1 where id=?",
                                s.get("vehicle_id"));
        }

        @Transactional(propagation = Propagation.MANDATORY)
        public void end(Map<String, Object> s, String status, String reason) {
                if (Set.of("Completed", "Cancelled", "Expired", "InterruptedByFault").contains(s.get("status")))
                        return;
                if (s.get("charging_point_id") != null) {
                        var p = db.row("select * from charging_points where id=? for update",
                                        s.get("charging_point_id"));
                        if (Objects.equals(p.get("held_session_id"), s.get("id")))
                                db.jdbc.update(
                                                "update charging_points set current_power_kw=0,status=case when status='OutOfService'"
                                                                + " then status when cable_connected then 'Occupied' else 'Available'"
                                                                + " end,held_session_id=case when cable_connected then held_session_id else null"
                                                                + " end,port_ready_at=case when cable_connected then port_ready_at else null"
                                                                + " end,resource_version=resource_version+1 where id=?",
                                                p.get("id"));
                }
                db.jdbc.update(
                                "update charging_sessions set status=?,termination_reason=?,ended_at=?,version=version+1"
                                                + " where id=?",
                                status,
                                reason,
                                OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                                s.get("id"));
                for (var a : db.rows(
                                "select * from resource_allocations where source_use_case in('UC14','UC20') and"
                                                + " reference_id=? and status='ACTIVE'",
                                s.get("id")))
                        allocation.finish(
                                        id(a, "id"), id(a, "owner_user_id"),
                                        status.equals("Expired") ? "EXPIRED" : "RELEASED");
                db.jdbc.update(
                                "update vehicles v set status=case when v.status='OutOfService' then v.status"
                                                + " when exists (select 1 from trips t where t.vehicle_id=v.id and t.status='Active')"
                                                + " and not v.cable_connected then 'InUse'"
                                                + " when v.ownership_type='PRIVATE' and not v.cable_connected then 'Available'"
                                                + " when v.battery_level is null or v.battery_level < 80 or v.cable_connected"
                                                + " then 'WaitingForCharge' else 'Available' end,"
                                                + " resource_version=v.resource_version+1 where v.id=? and v.status"
                                                + " in('Charging','WaitingForCharge')",
                                s.get("vehicle_id"));
                audit.record(
                                null, "END_CHARGING", "UC20", "SESSION", s.get("id"), reason, null, get(id(s, "id")));
                audit.notifyAfterCommit("CHARGING_ENDED", s.get("id"));
                if (s.get("charging_point_id") != null) {
                        pullForwardNextSession(
                                        db.row("select * from charging_points where id=? for update", s.get("charging_point_id")),
                                        OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
                }
        }

	@Transactional
	public void pullForwardScheduledSessions(OffsetDateTime now) {
		for (var port : db.rows(
				"select * from charging_points where status='Available' and readiness='VERIFIED' and not cable_connected and held_session_id is null order by id for update")) {
			pullForwardNextSession(port, now);
		}
	}

        private void pullForwardNextSession(Map<String, Object> port, OffsetDateTime now) {
                if (!"Available".equals(port.get("status"))
                                || Boolean.TRUE.equals(port.get("cable_connected"))
                                || port.get("held_session_id") != null
                                || !"VERIFIED".equals(port.get("readiness"))
                                || port.get("last_telemetry_at") == null
                                || time(port.get("last_telemetry_at")).plus(freshness).isBefore(now)) {
                        return;
                }

                long portId = id(port, "id");
                long hubId = id(port, "hub_id");

                if (db.count("select count(*) from hubs where id=? and operational_status='ACTIVE'", hubId) != 1
                                || db.count("select count(*) from incidents where charging_point_id=? and status in ('OPEN','ESCALATED')", portId) > 0) {
                        return;
                }

                var candidates = db.rows(
                                "select s.* from charging_sessions s join vehicles v on v.id=s.vehicle_id where s.charging_point_id=? and s.hub_id=? and s.status='Scheduled' and s.scheduled_start_time>? and (v.current_hub_id=? or v.ownership_type='SHARED') order by s.scheduled_start_time, s.id limit 1 for update of s, v",
                                portId, hubId, now, hubId);

                if (candidates.isEmpty()) {
                        return;
                }

                var next = candidates.getFirst();
                long sid = id(next, "id");
                long vehicleId = id(next, "vehicle_id");
                var vehicle = db.row("select * from vehicles where id=? for update", vehicleId);

                if (vehicle.get("battery_level") == null || !eligible(vehicle, next, now)) {
                        return;
                }

                Duration duration = Duration.between(time(next.get("scheduled_start_time")), time(next.get("scheduled_end_time")));
                if (duration.isNegative() || duration.isZero()) {
                        return;
                }
                var newEnd = now.plus(duration);

                var allocations = db.rows(
                                "select * from resource_allocations where reference_id=? and source_use_case in ('UC14','UC20') and status='ACTIVE' order by id for update",
                                sid);

                var portAllocations = allocations.stream()
                                .filter(a -> "CHARGING_POINT".equals(a.get("resource_type")) && id(a, "resource_id") == portId)
                                .toList();
                var vehicleAllocations = allocations.stream()
                                .filter(a -> "VEHICLE".equals(a.get("resource_type")) && id(a, "resource_id") == vehicleId)
                                .toList();

                if (allocations.size() != 2 || portAllocations.size() != 1 || vehicleAllocations.size() != 1
                                || !Objects.equals(next.get("allocation_id"), portAllocations.getFirst().get("id"))) {
                        return;
                }

                for (var a : allocations) {
                        if (allocation.overlap(a.get("resource_type").toString(), id(a, "resource_id"), now, newEnd, id(a, "id"))) {
                                return;
                        }
                }

                if (db.count(
                                "select count(*) from charging_sessions where vehicle_id=? and id<>? and status in ('Scheduled','Active','Paused') and scheduled_start_time<? and scheduled_end_time>?",
                                vehicleId, sid, newEnd, now) > 0
                                || !windowPower(hubId, now, newEnd, power(next, port), sid)) {
                        return;
                }

                var before = get(sid);

                for (var a : allocations) {
                        db.jdbc.update(
                                        "update resource_allocations set start_time=?, end_time=?, allocation_mode='IMMEDIATE', version=version+1 where id=? and status='ACTIVE'",
                                        now, newEnd, a.get("id"));
                }

                db.jdbc.update(
                                "update charging_points set allocation_version=allocation_version+1, resource_version=resource_version+1 where id=?",
                                portId);
                db.jdbc.update(
                                "update vehicles set allocation_version=allocation_version+1, resource_version=resource_version+1 where id=?",
                                vehicleId);
                db.jdbc.update(
                                "update charging_sessions set scheduled_start_time=?, scheduled_end_time=?, connection_deadline=null, version=version+1 where id=?",
                                now, newEnd, sid);

                try {
                        if (Boolean.TRUE.equals(port.get("cable_connected")) && Objects.equals(port.get("connected_vehicle_id"), vehicleId)) {
                                reconcile(sid);
                        }
                } catch (Exception ignored) {
                }

                audit.record(null, "PULL_FORWARD_CHARGING", "UC20", "SESSION", sid, "Cổng rảnh sớm; kéo lịch sạc về hiện tại", before, get(sid));
                audit.notifyAfterCommit("CHARGING_CHANGED", sid);
        }

        @Transactional
        public Object reorderQueue(Actor actor, Long hubId, List<Long> sessionIds) {
                check(actor != null && "Operator".equals(actor.role()), "FORBIDDEN", "Chỉ điều hành viên được thay đổi thứ tự hàng đợi");
                check(hubId != null && hubId > 0, "INVALID_HUB", "Hub không hợp lệ");
                check(sessionIds != null && !sessionIds.isEmpty() && sessionIds.stream().allMatch(sid -> sid != null && sid > 0),
                                "INVALID_QUEUE", "Danh sách phiên không được rỗng hoặc chứa ID không hợp lệ");

                var orderedIds = List.copyOf(sessionIds);
                check(new HashSet<>(orderedIds).size() == orderedIds.size(), "DUPLICATE_SESSION", "Danh sách chứa phiên trùng lặp");

                db.lockNetwork();
                db.row("select id from hubs where id=? for share", hubId);

                for (long sid : orderedIds.stream().sorted().toList()) {
                        var session = db.row("select * from charging_sessions where id=? for update", sid);
                        check(Objects.equals(session.get("hub_id"), hubId), "WRONG_HUB", "Phiên không thuộc Hub được chọn");
                        check(Set.of("Queued", "Scheduled").contains(session.get("status")), "INVALID_STATE", "Chỉ thay đổi thứ tự phiên đang Queued hoặc Scheduled");
                }

                var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                var expiresAt = now.plusHours(1);

                // Release unstarted scheduled sessions so recalculateQueue will reschedule them in the new order
                for (long sid : orderedIds) {
                        var session = db.row("select * from charging_sessions where id=? for update", sid);
                        if ("Scheduled".equals(session.get("status"))) {
                                for (var a : db.rows(
                                                "select * from resource_allocations where source_use_case in ('UC14','UC20') and reference_id=? and status='ACTIVE'",
                                                sid)) {
                                        allocation.finish(id(a, "id"), id(a, "owner_user_id"), "RELEASED");
                                }
                                if (session.get("charging_point_id") != null) {
                                        var p = db.row("select * from charging_points where id=? for update", session.get("charging_point_id"));
                                        if (Objects.equals(p.get("held_session_id"), sid)) {
                                                db.jdbc.update(
                                                                "update charging_points set current_power_kw=0,status=case when status='OutOfService' then status when cable_connected then 'Occupied' else 'Available' end,held_session_id=case when cable_connected then held_session_id else null end,port_ready_at=case when cable_connected then port_ready_at else null end,resource_version=resource_version+1 where id=?",
                                                                p.get("id"));
                                        }
                                }
                                db.jdbc.update(
                                                "update charging_sessions set status='Queued',charging_point_id=null,allocation_id=null,scheduled_start_time=null,scheduled_end_time=null,connection_deadline=null,version=version+1 where id=?",
                                                sid);
                        }
                }

                for (int index = 0; index < orderedIds.size(); index++) {
                        db.jdbc.update(
                                        "update charging_sessions set manual_override_rank=?, is_emergency_override=true, override_reason=?, override_expires_at=?, version=version+1 where id=?",
                                        index + 1, "Điều hành viên thay đổi thứ tự ưu tiên bằng kéo thả", expiresAt, orderedIds.get(index));
                }

                recalculateQueue();

                audit.record(actor.id(), "REORDER_QUEUE", "UC20", "HUB", hubId, "Operator reordered charging queue", null, null);
                audit.notifyAfterCommit("CHARGING_CHANGED", hubId);

                return orderedIds.stream().map(this::get).toList();
        }

        @Transactional(propagation = Propagation.MANDATORY)
        public void interrupt(String type, long resource) {
                for (var s : db.rows(
                                "select * from charging_sessions where "
                                                + (type.equals("VEHICLE") ? "vehicle_id" : "charging_point_id")
                                                + "=? and status in('Active','Paused') for update",
                                resource))
                        end(s, "InterruptedByFault", "DEVICE_FAULT");
        }

        @Transactional
        public Object recalculate(Actor actor) {
                recalculateQueue();
                audit.record(actor.id(), "RECALCULATE", "UC20", "NETWORK", 1, null, null, null);
                return map(
                                "configVersion",
                                db.row("select config_version from system_configs where id=1").get("config_version"));
        }

        @Transactional(propagation = Propagation.MANDATORY)
        public Object applyPlan(Actor actor, Map<String, Object> payload) {
                long sid = ((Number) payload.get("sessionId")).longValue(),
                                pid = ((Number) payload.get("pointId")).longValue();
                var s = db.row("select * from charging_sessions where id=? for update", sid);
                version(s, "version", ((Number) payload.get("expectedSessionVersion")).longValue());
                check(s.get("status").equals("Queued"), "INVALID_STATE", "Phiên không còn Queued");
                var p = db.row("select * from charging_points where id=? for update", pid);
                var v = db.row("select * from vehicles where id=? for update", s.get("vehicle_id"));
                var now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                check(
                                eligible(v, s, now)
                                                && v.get("battery_level") != null
                                                && Objects.equals(p.get("hub_id"), s.get("hub_id")),
                                "NOT_READY",
                                "Không thể lập lịch");
                var start = OffsetDateTime.parse(payload.get("startTime").toString());
                var end = OffsetDateTime.parse(payload.get("endTime").toString());
                check(
                                start.isAfter(now)
                                                && start.isBefore(end)
                                                && windowPower(id(s, "hub_id"), start, end, power(s, p), sid),
                                "PLAN_STALE",
                                "Lịch/công suất đã thay đổi");
                schedule(s, p, start, end);
                audit.record(actor.id(), "APPLY_CHARGING_PLAN", "UC20", "SESSION", sid, null, null, get(sid));
                return get(sid);
        }

        @Transactional
        public Object scheduleByOwner(Actor actor, ScheduleRequest r) {
                return commands.execute(
                                actor.id(),
                                "CHARGING_SCHEDULE",
                                r.commandId(),
                                r,
                                () -> {
                                        db.lockNetwork();
                                        var now = OffsetDateTime.now(clock)
                                                        .truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                                        check(
                                                        r.startTime().isAfter(now)
                                                                        && r.startTime().isBefore(r.endTime())
                                                                        && Duration.between(r.startTime(), r.endTime())
                                                                                        .toMinutes() <= 240,
                                                        "INVALID_WINDOW",
                                                        "Lịch tối đa 240 phút, bắt đầu tương lai");
                                        var v = db.row("select * from vehicles where id=? for update", r.vehicleId());
                                        check(
                                                        Objects.equals(v.get("owner_user_id"), actor.id())
                                                                        && actor.role().equals("PrivateEVOwner"),
                                                        "NOT_OWNER",
                                                        "Chỉ chủ xe cá nhân đặt trước");
                                        check(
                                                        db.count(
                                                                        "select count(*) from charging_sessions"
                                                                                        + " where (vehicle_id=? or user_id=?)"
                                                                                        + " and status in ('Scheduled','Active','Queued','PendingApproval','Paused')",
                                                                        r.vehicleId(),
                                                                        actor.id()) == 0,
                                                        "ALREADY_SCHEDULED",
                                                        "Xe cá nhân chỉ được đặt tối đa 1 lịch sạc tại một thời điểm. Vui lòng hoàn tất hoặc hủy lịch sạc hiện tại trước khi đặt lịch mới.");
                                        for (var ref : r.versions())
                                                allocation.lock(ref);
                                        check(
                                                        r.versions().stream()
                                                                        .anyMatch(x -> x.resourceType()
                                                                                        .equals("VEHICLE")
                                                                                        && x.resourceId().equals(
                                                                                                        r.vehicleId()))
                                                                        && r.versions().stream()
                                                                                        .anyMatch(x -> x.resourceType()
                                                                                                        .equals("CHARGING_POINT")
                                                                                                        && x.resourceId()
                                                                                                                        .equals(r.chargingPointId())),
                                                        "MISSING_VERSION",
                                                        "Thiếu version xe/cổng");
                                        var p = db.row("select * from charging_points where id=? for update",
                                                        r.chargingPointId());
                                        check(Objects.equals(p.get("hub_id"), r.hubId()), "WRONG_HUB",
                                                        "Cổng không thuộc Hub");
                                        check(
                                                        "VERIFIED".equals(p.get("readiness"))
                                                                        && !"OutOfService".equals(p.get("status")),
                                                        "PORT_UNAVAILABLE",
                                                        "Cổng sạc chưa sẵn sàng khai thác");
                                        check(
                                                        Objects.equals(vehicleConnector(r.vehicleId()),
                                                                        p.get("connector_type")),
                                                        "CONNECTOR_MISMATCH",
                                                        "Đầu cắm cổng sạc không tương thích với loại xe");
                                        // Allocate both calendars before inserting Scheduled: DB01 requires
                                        // allocation_id
                                        // on that INSERT. Avoid a transient Queued row, which would conflict with an
                                        // existing Active session even when this future window does not overlap it.
                                        long sid = db.jdbc.queryForObject(
                                                        "select nextval(pg_get_serial_sequence('charging_sessions','id'))",
                                                        Long.class);
                                        check(
                                                        windowPower(
                                                                        r.hubId(),
                                                                        r.startTime(),
                                                                        r.endTime(),
                                                                        power(map("vehicle_id", r.vehicleId()), p),
                                                                        sid),
                                                        "POWER_LIMIT",
                                                        "Lịch vượt công suất Hub");
                                        long aid = allocation.allocate(
                                                        allocation.current("CHARGING_POINT", r.chargingPointId()),
                                                        actor.id(),
                                                        "UC20",
                                                        sid,
                                                        r.startTime(),
                                                        r.endTime(),
                                                        null);
                                        allocation.allocate(
                                                        allocation.current("VEHICLE", r.vehicleId()),
                                                        actor.id(),
                                                        "UC20",
                                                        sid,
                                                        r.startTime(),
                                                        r.endTime(),
                                                        null);
                                        db.jdbc.update(
                                                        "insert into"
                                                                        + " charging_sessions(id,code,vehicle_id,user_id,hub_id,charging_point_id,allocation_id,request_source,status,scheduled_start_time,scheduled_end_time,queued_at,battery_at_request,scheduling_config_version)"
                                                                        + " values (?,?,?,?,?,?,?,'PRIVATE_ADVANCE','Scheduled',?,?,?,?,(select"
                                                                        + " config_version from system_configs where id=1))",
                                                        sid,
                                                        "CS-" + UUID.randomUUID().toString().substring(0, 20),
                                                        r.vehicleId(),
                                                        actor.id(),
                                                        r.hubId(),
                                                        r.chargingPointId(),
                                                        aid,
                                                        r.startTime(),
                                                        r.endTime(),
                                                        now,
                                                        v.get("battery_level"));
                                        audit.record(null, "SCHEDULE", "UC20", "SESSION", sid, null, null, get(sid));
                                        audit.record(
                                                        actor.id(), "ADVANCE_CHARGING", "UC14", "SESSION", sid, null,
                                                        null, get(sid));
                                        return get(sid);
                                });
        }

        @Transactional
        public Object cancel(Actor actor, long id, ChargingOperationRequest r) {
                return commands.execute(
                                actor.id(),
                                "CHARGING_CANCEL",
                                r.commandId(),
                                map("sessionId", id, "request", r),
                                () -> {
                                        db.lockNetwork();
                                        var s = db.row("select * from charging_sessions where id=? for update", id);
                                        check(
                                                        Objects.equals(s.get("user_id"), actor.id()), "NOT_OWNER",
                                                        "Chỉ chủ phiên được hủy");
                                        check(
                                                        !"AUTO_POST_RETURN".equals(s.get("request_source"))
                                                                        && !"AUTO_HUB_SCAN".equals(
                                                                                        s.get("request_source")),
                                                        "SYSTEM_MANAGED",
                                                        "Không thể hủy phiên sạc tự động của đội xe dùng chung.");
                                        if (s.get("status").equals("Cancelled"))
                                                return get(id);
                                        version(s, "version", r.expectedVersion());
                                        check(
                                                        Set.of("Queued", "Scheduled").contains(s.get("status")),
                                                        "INVALID_STATE",
                                                        "Chỉ hủy trước sử dụng");
                                        end(s, "Cancelled", "OWNER_CANCELLED");
                                        return get(id);
                                });
        }

        @Transactional
        public Object checkInByOwner(Actor actor, long id, ChargingOperationRequest r) {
                return commands.execute(
                                actor.id(),
                                "CHARGING_CHECKIN",
                                r.commandId(),
                                map("sessionId", id, "request", r),
                                () -> {
                                        db.lockNetwork();
                                        var s = db.row("select * from charging_sessions where id=? for update", id);
                                        check(
                                                        "PrivateEVOwner".equals(actor.role())
                                                                        && Objects.equals(s.get("user_id"), actor.id()),
                                                        "NOT_OWNER",
                                                        "Chỉ chủ xe cá nhân sở hữu lịch sạc được nhận sạc.");
                                        if ("Active".equals(s.get("status")))
                                                return get(id);
                                        version(s, "version", r.expectedVersion());
                                        check(
                                                        "Scheduled".equals(s.get("status")),
                                                        "INVALID_STATE",
                                                        "Chỉ có thể nhận sạc khi lịch ở trạng thái Scheduled.");
                                        var now = OffsetDateTime.now(clock)
                                                        .truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                                        check(
                                                        !time(s.get("scheduled_start_time")).isAfter(now)
                                                                        && time(s.get("scheduled_end_time"))
                                                                                        .isAfter(now),
                                                        "OUTSIDE_WINDOW",
                                                        "Chưa đến khung giờ nhận sạc hoặc lịch sạc đã kết thúc.");
                                        var p = db.row(
                                                        "select * from charging_points where id=? for update",
                                                        s.get("charging_point_id"));
                                        var v = db.row("select * from vehicles where id=? for update",
                                                        s.get("vehicle_id"));
                                        check(
                                                        "PRIVATE".equals(v.get("ownership_type"))
                                                                        && Objects.equals(v.get("owner_user_id"),
                                                                                        actor.id()),
                                                        "NOT_OWNER",
                                                        "Xe không thuộc sở hữu cá nhân của tài khoản.");
                                        check(
                                                        "VERIFIED".equals(p.get("readiness"))
                                                                        && Objects.equals(p.get("hub_id"),
                                                                                        s.get("hub_id"))
                                                                        && Set.of("Available", "Reserved")
                                                                                        .contains(p.get("status"))
                                                                        && !Boolean.TRUE.equals(
                                                                                        p.get("cable_connected"))
                                                                        && (p.get("held_session_id") == null
                                                                                        || Objects.equals(p.get(
                                                                                                        "held_session_id"),
                                                                                                        id)),
                                                        "PORT_UNAVAILABLE",
                                                        "Cổng sạc hiện không khả dụng hoặc đang được phiên khác sử dụng.");
                                        check(
                                                        "VERIFIED".equals(v.get("readiness"))
                                                                        && !"OutOfService".equals(v.get("status"))
                                                                        && !Boolean.TRUE.equals(
                                                                                        v.get("cable_connected")),
                                                        "VEHICLE_UNAVAILABLE",
                                                        "Xe cá nhân chưa sẵn sàng hoặc đang kết nối cáp ở nơi khác.");
                                        var before = get(id);
                                        db.jdbc.update(
                                                        "update charging_points set"
                                                                        + " cable_connected=true,connected_vehicle_id=?,held_session_id=?,status='Occupied',port_ready_at=coalesce(port_ready_at,?),last_telemetry_at=?,resource_version=resource_version+1"
                                                                        + " where id=?",
                                                        v.get("id"),
                                                        id,
                                                        now,
                                                        now,
                                                        p.get("id"));
                                        db.jdbc.update(
                                                        "update vehicles set"
                                                                        + " cable_connected=true,current_hub_id=?,last_telemetry_at=?,resource_version=resource_version+1"
                                                                        + " where id=?",
                                                        s.get("hub_id"),
                                                        now,
                                                        v.get("id"));
                                        start(s);
                                        db.jdbc.update(
                                                        "insert into"
                                                                        + " telemetry_events(event_id,device_type,device_code,event_type,source,occurred_at,processing_status,payload,processed_at)"
                                                                        + " values"
                                                                        + " (?,'CHARGING_POINT',?,'CABLE_CONNECTED','SIMULATED',?,'APPLIED',jsonb_build_object('sessionId',cast(? as bigint),'emitter','OWNER_APP_CHECKIN','vehicleCode',cast(? as text)),?)",
                                                        "OWNER-CHECKIN-" + UUID.randomUUID(),
                                                        p.get("code"),
                                                        now,
                                                        id,
                                                        v.get("code"),
                                                        now);
                                        var result = get(id);
                                        audit.record(
                                                        actor.id(),
                                                        "OWNER_CHECKIN_CHARGING",
                                                        "UC14",
                                                        "SESSION",
                                                        id,
                                                        "Chủ xe xác nhận nhận sạc",
                                                        before,
                                                        result);
                                        audit.notifyAfterCommit("CHARGING_CHANGED", id);
                                        return result;
                                });
        }

        @Transactional
        public Object recover(Actor actor, long original, ChargingOperationRequest r) {
                return commands.execute(
                                actor.id(),
                                "CHARGING_RECOVERY",
                                r.commandId(),
                                map("original", original, "request", r),
                                () -> {
                                        db.lockNetwork();
                                        var old = db.row("select * from charging_sessions where id=? for update",
                                                        original);
                                        check(
                                                        old.get("status").equals("InterruptedByFault"),
                                                        "INVALID_STATE",
                                                        "Phiên gốc chưa bị ngắt bởi lỗi");
                                        var existing = db.rows(
                                                        "select id from charging_sessions where recovery_of_session_id=?",
                                                        original);
                                        if (!existing.isEmpty())
                                                return get(id(existing.getFirst(), "id"));
                                        version(old, "version", r.expectedVersion());
                                        check(
                                                        r.reason() != null && !r.reason().isBlank(),
                                                        "REASON_REQUIRED",
                                                        "Cần xác nhận sạc lại");
                                        var v = db.row("select * from vehicles where id=?", old.get("vehicle_id"));
                                        long sid = db.jdbc.queryForObject(
                                                        "insert into"
                                                                        + " charging_sessions(code,vehicle_id,user_id,hub_id,recovery_of_session_id,request_source,battery_at_request,queued_at)"
                                                                        + " values (?,?,?,?,?,'FAULT_RECOVERY',?,?) returning id",
                                                        Long.class,
                                                        "CS-" + UUID.randomUUID().toString().substring(0, 20),
                                                        old.get("vehicle_id"),
                                                        old.get("user_id"),
                                                        old.get("hub_id"),
                                                        original,
                                                        v.get("battery_level"),
                                                        OffsetDateTime.now(clock).truncatedTo(
                                                                        java.time.temporal.ChronoUnit.MICROS));
                                        audit.record(
                                                        actor.id(), "RECOVER_CHARGING", "UC20", "SESSION", sid,
                                                        r.reason(), null, get(sid));
                                        return get(sid);
                                });
        }
}
