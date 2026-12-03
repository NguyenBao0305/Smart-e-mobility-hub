package com.room209.semh.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.room209.semh.common.enums.*;
import com.room209.semh.domain.entity.*;
import com.room209.semh.domain.repository.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class LocalReservationService {
    private final ReservationRepository reservations;
    private final UserRepository users;
    private final VehicleRepository vehicles;
    private final ParkingSpaceRepository spaces;
    private final SystemConfigRepository configs;
    private final ProcessedCommandRepository commands;
    private final ResourceAllocationService allocations;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ResourceAllocationRepository allocationRecords;
    private final HubRepository hubs;
    private final Clock clock;
    public LocalReservationService(ReservationRepository reservations, UserRepository users, VehicleRepository vehicles,
            ParkingSpaceRepository spaces, SystemConfigRepository configs, ProcessedCommandRepository commands,
            ResourceAllocationService allocations, JdbcTemplate jdbc, ObjectMapper json,ResourceAllocationRepository allocationRecords,HubRepository hubs,Clock clock) {
        this.reservations=reservations; this.users=users; this.vehicles=vehicles; this.spaces=spaces; this.configs=configs;
        this.commands=commands; this.allocations=allocations; this.jdbc=jdbc; this.json=json;this.allocationRecords=allocationRecords;this.hubs=hubs;this.clock=clock;
    }
    public record View(Long id, String code, String type, String status, Long hubId, String hubName,
            Long vehicleId, Long parkingSpaceId, String startsAt, String endsAt, String expiresAt, Long version,
            String vehicleCode, String parkingSpaceCode, String checkedInAt, String completedAt) {}
    public record Page(List<View> items, int page, int size, long totalElements, int totalPages) {}
    public record ParkingOption(Long id,String code,String status,Long resourceVersion,Long allocationVersion) {}
    private Vehicle privateVehicle(User user,Long id){var v=vehicles.findById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));if(v.getOwnershipType()!=OwnershipType.PRIVATE||v.getOwnerUser()==null||!v.getOwnerUser().getId().equals(user.getId()))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Xe không thuộc tài khoản này.");return v;}
    private void futureRange(OffsetDateTime start,OffsetDateTime end){if(start==null||end==null||!start.isAfter(OffsetDateTime.now(clock))||!end.isAfter(start))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Khoảng giờ đặt trước không hợp lệ.");}

    private void validatePrivateParkingReservationAvailability(Long userId, Long vehicleId) {
        List<ReservationType> types = List.of(ReservationType.PRIVATE_PARKING_ADVANCE);
        List<ReservationStatus> statuses = List.of(ReservationStatus.Confirmed, ReservationStatus.Active);
        if (reservations.existsByUserIdAndReservationTypeInAndStatusIn(userId, types, statuses)
                || (vehicleId != null && reservations.existsByVehicleIdAndReservationTypeInAndStatusIn(vehicleId, types, statuses))) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Bạn đang có một lượt đặt chỗ đỗ chưa kết thúc. Vui lòng trả chỗ trước khi đặt chỗ khác.");
        }
    }

    @Transactional(readOnly=true)
    public List<ParkingOption> parkingOptions(String email,Long vehicleId,Long hubId,OffsetDateTime start,OffsetDateTime end){
        start=start.truncatedTo(java.time.temporal.ChronoUnit.MICROS);end=end.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var user=actor(email);privateVehicle(user,vehicleId);futureRange(start,end);
        validatePrivateParkingReservationAvailability(user.getId(), vehicleId);
        var hub=hubs.findById(hubId).filter(h->h.getOperationalStatus()==HubOperationalStatus.ACTIVE).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
        final var startAt=start;final var endAt=end;
        final boolean isNearFuture = startAt.isBefore(OffsetDateTime.now(clock).plusMinutes(30));
        return spaces.findByHubIdOrderByCodeAsc(hub.getId()).stream().filter(s->s.getStatus()!=ParkingSpaceStatus.OutOfService && s.getReadiness()==ResourceReadiness.VERIFIED)
            .filter(s->!isNearFuture || s.getStatus() == ParkingSpaceStatus.Available)
            .filter(s->allocationRecords.findOverlappingActiveAllocations(AllocatableResourceType.PARKING_SPACE,s.getId(),startAt,endAt).isEmpty())
            .map(s->new ParkingOption(s.getId(),s.getCode(),s.getStatus().name(),s.getResourceVersion(),s.getAllocationVersion())).toList();
    }
    @Transactional
    public View reallocateFallback(String email, Long reservationId) {
        var user = actor(email);
        var r = reservations.findById(reservationId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đặt chỗ."));
        if (!r.getUser().getId().equals(user.getId())) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if (r.getStatus() != ReservationStatus.Confirmed || r.getReservationType() != ReservationType.PRIVATE_PARKING_ADVANCE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Chỉ hỗ trợ đổi ô đỗ dự phòng cho đặt trước xe cá nhân đang có hiệu lực.");
        }
        var hub = r.getHub();
        var currentSpace = r.getParkingSpace();
        var startAt = r.getStartTime();
        var endAt = r.getEndTime();

        var alternativeSpace = spaces.findByHubIdOrderByCodeAsc(hub.getId()).stream()
            .filter(s -> currentSpace == null || !s.getId().equals(currentSpace.getId()))
            .filter(s -> s.getStatus() != ParkingSpaceStatus.OutOfService && s.getReadiness() == ResourceReadiness.VERIFIED)
            .filter(s -> allocationRecords.findOverlappingActiveAllocations(AllocatableResourceType.PARKING_SPACE, s.getId(), startAt, endAt).isEmpty())
            .findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Toàn bộ các ô đỗ khác tại Hub này đều đã kín lịch. Vui lòng liên hệ nhân viên vận hành (Operator UC19) để hỗ trợ."));

        var oldAlloc = r.getAllocation();
        if (oldAlloc != null) {
            oldAlloc.setStatus(AllocationStatus.RELEASED);
            oldAlloc.setReleasedAt(OffsetDateTime.now(clock));
            allocations.releaseAllocation(oldAlloc.getId(), user.getId(), AllocationStatus.RELEASED);
        }

        var newAlloc = allocations.checkAndAllocate(new ResourceAllocationService.AllocationCommand(
            AllocatableResourceType.PARKING_SPACE, alternativeSpace.getId(), user, AllocationMode.FUTURE, "UC19_FALLBACK",
            startAt, endAt, alternativeSpace.getResourceVersion(), alternativeSpace.getAllocationVersion(), null
        )).allocation();
        newAlloc.setReferenceId(r.getId());

        r.setParkingSpace(alternativeSpace);
        r.setAllocation(newAlloc);
        var saved = reservations.saveAndFlush(r);
        return view(saved);
    }
    @Transactional
    public View advance(String email,Long vehicleId,Long spaceId,OffsetDateTime start,OffsetDateTime end,Long resourceVersion,Long allocationVersion,String commandId){
        final var startAt=start.truncatedTo(java.time.temporal.ChronoUnit.MICROS);final var endAt=end.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var user=actor(email);return once(user,"RESERVE_PARKING_ADVANCE",commandId,vehicleId+":"+spaceId+":"+startAt+":"+endAt+":"+resourceVersion+":"+allocationVersion,201,()->{
            var vehicle=privateVehicle(user,vehicleId);
            futureRange(startAt,endAt);
            validatePrivateParkingReservationAvailability(user.getId(), vehicle.getId());
            var space=spaces.findById(spaceId).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
            var allocation=allocations.checkAndAllocate(new ResourceAllocationService.AllocationCommand(AllocatableResourceType.PARKING_SPACE,spaceId,user,AllocationMode.FUTURE,"UC13",startAt,endAt,resourceVersion,allocationVersion,null)).allocation();
            int timeout=configs.findById(1).map(SystemConfig::getReservationTimeoutMinutes).orElse(15);
            var r=new Reservation();r.setCode("RS-"+UUID.randomUUID().toString().substring(0,18).toUpperCase(Locale.ROOT));r.setUser(user);r.setHub(space.getHub());r.setVehicle(vehicle);r.setParkingSpace(space);r.setAllocation(allocation);r.setReservationType(ReservationType.PRIVATE_PARKING_ADVANCE);r.setStartTime(startAt);r.setEndTime(endAt);r.setExpiresAt(startAt.plusMinutes(timeout).isBefore(endAt)?startAt.plusMinutes(timeout):endAt);
            var saved=reservations.saveAndFlush(r);allocation.setReferenceId(saved.getId());return view(saved);
        });
    }
    private View view(Reservation r) {
        return new View(r.getId(),r.getCode(),r.getReservationType().name(),r.getStatus().name(),r.getHub().getId(),
            r.getHub().getName(),r.getVehicle()==null?null:r.getVehicle().getId(),r.getParkingSpace()==null?null:r.getParkingSpace().getId(),
            r.getStartTime().toString(),r.getEndTime().toString(),r.getExpiresAt().toString(),r.getVersion(),
            r.getVehicle()==null?null:r.getVehicle().getCode(),r.getParkingSpace()==null?null:r.getParkingSpace().getCode(),
            r.getCheckedInAt()==null?null:r.getCheckedInAt().toString(),r.getCompletedAt()==null?null:r.getCompletedAt().toString());
    }
    private User actor(String email) {
        var user=users.findByEmailIgnoreCase(email).orElseThrow(()->new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        if(user.getStatus()!=UserStatus.Active) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return user;
    }
    private void lockActor(Long id) {
        jdbc.execute((ConnectionCallback<Void>) con -> { try(var ps=con.prepareStatement("select pg_advisory_xact_lock(?)")) { ps.setLong(1,id); ps.execute(); } return null; });
    }
    private String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
    private View once(User actor, String action, String key, String payload, int status, Supplier<View> work) {
        lockActor(actor.getId());
        String fingerprint=hash(payload);
        var old=commands.findByActorUserIdAndActionTypeAndCommandId(actor.getId(),action,key);
        try {
            if(old.isPresent()) {
                if(!old.get().getPayloadHash().equals(fingerprint)) throw new ResponseStatusException(HttpStatus.CONFLICT,"Mã yêu cầu đã được dùng cho dữ liệu khác.");
                return json.readValue(old.get().getResponseJson(),View.class);
            }
            View result=work.get();
            var command=new ProcessedCommand(); command.setActorUser(actor); command.setActionType(action); command.setCommandId(key);
            command.setPayloadHash(fingerprint); command.setHttpStatus(status); command.setResponseJson(json.writeValueAsString(result)); commands.saveAndFlush(command);
            return result;
        } catch(com.fasterxml.jackson.core.JsonProcessingException ex) { throw new IllegalStateException("Cannot store command result",ex); }
    }
    @Transactional
    public View create(String email, boolean vehicle, Long resourceId, Long resourceVersion, Long allocationVersion, String commandId) {
        User user=actor(email);
        String action=vehicle?"RESERVE_VEHICLE":"RESERVE_PARKING";
        return once(user,action,commandId,resourceId+":"+resourceVersion+":"+allocationVersion,201,()->{
            if (vehicle) {
                if (reservations.existsByUserIdAndReservationTypeInAndStatusIn(user.getId(),
                        List.of(ReservationType.VEHICLE_IMMEDIATE, ReservationType.VEHICLE_DIRECT_PICKUP),
                        List.of(ReservationStatus.Confirmed, ReservationStatus.Active))) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Bạn đang có một lượt đặt xe chưa kết thúc.");
                }
            } else {
                if (reservations.existsByUserIdAndReservationTypeInAndStatusIn(user.getId(),
                        List.of(ReservationType.PARKING_IMMEDIATE),
                        List.of(ReservationStatus.Confirmed))) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Bạn đang có một lượt giữ chỗ đỗ chưa kết thúc.");
                }
                Long activeTrips = jdbc.queryForObject(
                    "select count(*) from trips where user_id=? and status='Active'", Long.class, user.getId());
                if (activeTrips == null || activeTrips == 0) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Bạn phải nhận xe (đang trong chuyến đi) trước khi đặt giữ chỗ đỗ.");
                }
            }
            Vehicle v=vehicle?vehicles.findById(resourceId).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND)):null;
            ParkingSpace p=vehicle?null:spaces.findById(resourceId).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
            Hub hub=vehicle?v.getCurrentHub():p.getHub();
            if(hub==null || hub.getOperationalStatus()!=HubOperationalStatus.ACTIVE) throw new ResponseStatusException(HttpStatus.CONFLICT,"Hub không hoạt động.");
            int minutes=configs.findById(1).map(SystemConfig::getReservationTimeoutMinutes).orElse(15);
            OffsetDateTime now=OffsetDateTime.now(clock), expires=now.plusMinutes(minutes);

            var allocation=allocations.checkAndAllocate(new ResourceAllocationService.AllocationCommand(vehicle?AllocatableResourceType.VEHICLE:AllocatableResourceType.PARKING_SPACE,
                resourceId,user,AllocationMode.IMMEDIATE,vehicle?"UC06":"UC07",now,expires,resourceVersion,allocationVersion,null)).allocation();
            var reservation=new Reservation(); reservation.setCode("RS-"+UUID.randomUUID().toString().substring(0,18).toUpperCase(Locale.ROOT));
            reservation.setUser(user); reservation.setHub(hub); reservation.setVehicle(v);
            reservation.setParkingSpace(p);
            reservation.setAllocation(allocation);
            reservation.setReservationType(vehicle?ReservationType.VEHICLE_IMMEDIATE:ReservationType.PARKING_IMMEDIATE);
            reservation.setStartTime(now); reservation.setEndTime(expires); reservation.setExpiresAt(expires);
            var saved=reservations.saveAndFlush(reservation); allocation.setReferenceId(saved.getId());

            return view(saved);
        });
    }
    @Transactional
    public View cancel(String email, Long id, Long expectedVersion, String commandId) {
        User user=actor(email);
        return once(user,"CANCEL_RESERVATION",commandId,id+":"+expectedVersion,200,()->{
            var r=reservations.findForUpdate(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
            if(!r.getUser().getId().equals(user.getId())) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            if(!r.getVersion().equals(expectedVersion)) throw new ResponseStatusException(HttpStatus.CONFLICT,"Đặt chỗ đã thay đổi.");
            if(r.getStatus()!=ReservationStatus.Confirmed) throw new ResponseStatusException(HttpStatus.CONFLICT,"Không thể hủy ở trạng thái hiện tại.");
            allocations.releaseAllocation(r.getAllocation().getId(),user.getId(),AllocationStatus.CANCELLED);
            r.setStatus(ReservationStatus.Cancelled); r.setCancelledAt(OffsetDateTime.now(clock)); reservations.saveAndFlush(r);
            return view(r);
        });
    }
    @Transactional(readOnly=true)
    public Page history(String email, int page, int size) {
        if(page<0 || size<1 || size>100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var all=reservations.findByUserIdOrderByCreatedAtDesc(actor(email).getId());
        int from=(int)Math.min((long)page*size,all.size()),to=Math.min(from+size,all.size());
        return new Page(all.subList(from,to).stream().map(this::view).toList(),page,size,all.size(),(all.size()+size-1)/size);
    }
    @Transactional
    public void expire(Long id) {
        var opt=reservations.findForUpdate(id); if(opt.isEmpty())return;
        var r=opt.get();
        if(r.getStatus()!=ReservationStatus.Confirmed || r.getExpiresAt().isAfter(OffsetDateTime.now(clock))) return;
        if (r.getReservationType() == ReservationType.PARKING_IMMEDIATE) {
            Long activeTrips = jdbc.queryForObject(
                "select count(*) from trips where user_id=? and status='Active'", Long.class, r.getUser().getId());
            if (activeTrips != null && activeTrips > 0) return;
        }
        allocations.releaseAllocation(r.getAllocation().getId(),r.getUser().getId(),AllocationStatus.EXPIRED);
        r.setStatus(ReservationStatus.Expired); reservations.saveAndFlush(r);
    }

    @Transactional
    public View checkInParking(String email, Long id, Long expectedVersion, String commandId) {
        User user = actor(email);
        return once(user, "CHECKIN_PARKING", commandId, id + ":" + expectedVersion, 200, () -> {
            Reservation r = reservations.findForUpdate(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đặt chỗ."));
            if (!Objects.equals(r.getUser().getId(), user.getId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Phiếu đặt chỗ không thuộc tài khoản này.");
            }
            if (r.getReservationType() != ReservationType.PRIVATE_PARKING_ADVANCE) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Chỉ hỗ trợ nhận chỗ cho đặt trước ô đỗ xe cá nhân.");
            }
            if (expectedVersion == null || !Objects.equals(r.getVersion(), expectedVersion)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Đặt chỗ đã thay đổi, vui lòng tải lại.");
            }
            if (r.getStatus() != ReservationStatus.Confirmed) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Đặt chỗ không ở trạng thái có thể nhận.");
            }
            OffsetDateTime now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            if (now.isBefore(r.getStartTime())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Chưa đến khung giờ nhận chỗ đỗ xe.");
            }
            if (!now.isBefore(r.getEndTime()) || !now.isBefore(r.getExpiresAt())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Phiếu đặt chỗ đã quá hạn nhận chỗ.");
            }
            ParkingSpace space = spaces.findForUpdate(r.getParkingSpace().getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy ô đỗ."));
            Vehicle vehicle = vehicles.findForUpdate(r.getVehicle().getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy xe cá nhân."));
            if (space.getStatus() == ParkingSpaceStatus.OutOfService) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Ô đỗ đang ngừng hoạt động. Vui lòng chọn Đổi ô đỗ dự phòng.");
            }
            Long occupiedCount = jdbc.queryForObject(
                "select count(*) from vehicles where current_parking_space_id=?", Long.class, space.getId());
            if (space.getStatus() == ParkingSpaceStatus.Occupied || (occupiedCount != null && occupiedCount > 0)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Ô đỗ hiện đang có xe chiếm dụng. Vui lòng chọn Đổi ô đỗ dự phòng.");
            }
            if (vehicle.getCurrentParkingSpace() != null || vehicle.isCableConnected()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Xe của bạn đang đỗ tại ô khác hoặc đang kết nối cáp sạc.");
            }

            space.setStatus(ParkingSpaceStatus.Occupied);
            space.setActiveHoldId(null);
            space.setHeldByUser(null);
            space.setLastUpdatedAt(now);

            vehicle.setCurrentHub(r.getHub());
            vehicle.setCurrentParkingSpace(space);

            r.setStatus(ReservationStatus.Active);
            r.setCheckedInAt(now);

            spaces.saveAndFlush(space);
            vehicles.saveAndFlush(vehicle);
            reservations.saveAndFlush(r);

            return view(r);
        });
    }

    @Transactional
    public View checkOutParking(String email, Long id, Long expectedVersion, String commandId) {
        User user = actor(email);
        return once(user, "CHECKOUT_PARKING", commandId, id + ":" + expectedVersion, 200, () -> {
            Reservation r = reservations.findForUpdate(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đặt chỗ."));
            if (!Objects.equals(r.getUser().getId(), user.getId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Phiếu đặt chỗ không thuộc tài khoản này.");
            }
            if (r.getReservationType() != ReservationType.PRIVATE_PARKING_ADVANCE) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Chỉ hỗ trợ trả chỗ cho đặt trước ô đỗ xe cá nhân.");
            }
            if (expectedVersion == null || !Objects.equals(r.getVersion(), expectedVersion)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Đặt chỗ đã thay đổi, vui lòng tải lại.");
            }
            if (r.getStatus() != ReservationStatus.Active) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Đặt chỗ chưa ở trạng thái đang đỗ xe.");
            }
            completePrivateParking(r);
            return view(r);
        });
    }

    @Transactional
    public void autoCompleteOverdueParking(Long id) {
        Optional<Reservation> existing = reservations.findForUpdate(id);
        if (existing.isEmpty()) return;
        Reservation r = existing.get();
        OffsetDateTime now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        if (r.getReservationType() != ReservationType.PRIVATE_PARKING_ADVANCE
            || r.getStatus() != ReservationStatus.Active
            || r.getEndTime().isAfter(now)) {
            return;
        }
        completePrivateParking(r);
    }

    private void completePrivateParking(Reservation r) {
        ParkingSpace space = r.getParkingSpace() == null ? null : spaces.findForUpdate(r.getParkingSpace().getId()).orElse(null);
        Vehicle vehicle = r.getVehicle() == null ? null : vehicles.findForUpdate(r.getVehicle().getId()).orElse(null);

        if (r.getAllocation() != null) {
            allocations.releaseAllocation(r.getAllocation().getId(), r.getUser().getId(), AllocationStatus.CONSUMED);
        }

        OffsetDateTime now = OffsetDateTime.now(clock).truncatedTo(java.time.temporal.ChronoUnit.MICROS);

        if (vehicle != null) {
            if (vehicle.getCurrentParkingSpace() != null && space != null
                && Objects.equals(vehicle.getCurrentParkingSpace().getId(), space.getId())) {
                vehicle.setCurrentParkingSpace(null);
            }
            if (vehicle.getOwnershipType() == OwnershipType.PRIVATE
                && !vehicle.isCableConnected()
                && vehicle.getCurrentParkingSpace() == null) {
                vehicle.setCurrentHub(null);
            }
            vehicles.saveAndFlush(vehicle);
        }

        if (space != null) {
            if (space.getStatus() != ParkingSpaceStatus.OutOfService) {
                space.setStatus(ParkingSpaceStatus.Available);
            }
            space.setActiveHoldId(null);
            space.setHeldByUser(null);
            space.setLastUpdatedAt(now);
            spaces.saveAndFlush(space);
        }

        r.setStatus(ReservationStatus.Completed);
        r.setCompletedAt(now);
        reservations.saveAndFlush(r);
    }
}
