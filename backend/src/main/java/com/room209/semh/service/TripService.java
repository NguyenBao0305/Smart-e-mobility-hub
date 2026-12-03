package com.room209.semh.service;

import com.room209.semh.common.enums.*;
import com.room209.semh.domain.entity.*;
import com.room209.semh.domain.policy.ResourceEligibilityPolicy;
import com.room209.semh.domain.repository.*;
import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.time.Duration;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.context.ApplicationEventPublisher;

@Service
public class TripService {
    private final UserRepository users; private final TripRepository trips; private final ReservationRepository reservations;
    private final HubRepository hubs; private final ParkingSpaceRepository spaces; private final VehicleRepository vehicles;
    private final IdempotentCommandService commands; private final ResourceEligibilityPolicy eligibility; private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final ResourceAllocationService allocator;private final SystemConfigRepository configs;private final ResourceAllocationRepository allocationRecords;
    public TripService(UserRepository users,TripRepository trips,ReservationRepository reservations,HubRepository hubs,
        ParkingSpaceRepository spaces,VehicleRepository vehicles,IdempotentCommandService commands,ResourceEligibilityPolicy eligibility,AuditService audit,ApplicationEventPublisher events,ResourceAllocationService allocator,SystemConfigRepository configs,ResourceAllocationRepository allocationRecords) {
        this.users=users;this.trips=trips;this.reservations=reservations;this.hubs=hubs;this.spaces=spaces;this.vehicles=vehicles;this.commands=commands;this.eligibility=eligibility;this.audit=audit;this.events=events;this.allocator=allocator;this.configs=configs;this.allocationRecords=allocationRecords;
    }
    public record Pickup(@NotBlank @Size(max=80) String commandId,Long reservationId,@NotBlank String vehicleCode,
        Long expectedReservationVersion,@NotNull Long expectedResourceVersion,Long expectedAllocationVersion) {}
    public record Return(@NotBlank @Size(max=80) String commandId,@NotNull Long tripId,@NotNull Long destinationHubId,
        @NotNull Long parkingSpaceId,@NotNull Long expectedTripVersion,@NotNull Long expectedResourceVersion,
        @NotNull Long expectedParkingVersion,@NotNull Long expectedParkingAllocationVersion) {}
    public record AssistedReturn(@jakarta.validation.Valid @NotNull Return request,@NotBlank @Size(max=500) String reason) {}
    public record View(Long id,String code,String status,Long reservationId,String vehicleCode,Long vehicleId,
        String startHub,String endHub,String startedAt,String endedAt,Integer batteryLevel,Long version,
        Long vehicleResourceVersion,String autoChargingError,Long ownerId,String ownerName,String ownerStatus) {}
    public record Page(List<View> items,int page,int size,long totalElements,int totalPages) {}
    public record LowBatteryReturned(Long tripId) {}
    private User actor(String email){return users.findByEmailIgnoreCase(email).orElseThrow(()->new ResponseStatusException(HttpStatus.UNAUTHORIZED));}
    private View view(Trip t){return new View(t.getId(),t.getCode(),t.getStatus().name(),t.getReservation().getId(),t.getVehicle().getCode(),t.getVehicle().getId(),t.getStartHub().getName(),t.getEndHub()==null?null:t.getEndHub().getName(),t.getStartedAt().toString(),t.getEndedAt()==null?null:t.getEndedAt().toString(),t.getVehicle().getBatteryLevel(),t.getVersion(),t.getVehicle().getResourceVersion(),t.getAutoChargingError(),t.getUser().getId(),t.getUser().getFullName(),t.getUser().getStatus().name());}
    @Transactional public View pickup(String email,Pickup p){
        var user=actor(email);
        return commands.execute(user,"TRIP_PICKUP",p.commandId(),p,201,View.class,()->{
            Reservation r;Long resourceVersion=p.expectedResourceVersion();Long reservationVersion=p.expectedReservationVersion();
            if(p.reservationId()!=null){r=reservations.findForUpdate(p.reservationId()).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));}
            else {
                if(p.expectedAllocationVersion()==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Cần phiên bản cấp phát của xe.");
                if(reservations.existsByUserIdAndReservationTypeInAndStatusIn(user.getId(),List.of(ReservationType.VEHICLE_IMMEDIATE,ReservationType.VEHICLE_DIRECT_PICKUP),List.of(ReservationStatus.Confirmed,ReservationStatus.Active)))throw new ResponseStatusException(HttpStatus.CONFLICT,"Bạn đang có một lượt đặt xe chưa kết thúc.");
                var direct=vehicles.findByCodeIgnoreCase(p.vehicleCode()).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
                if(direct.getCurrentHub()==null||direct.getCurrentHub().getOperationalStatus()!=HubOperationalStatus.ACTIVE)throw new ResponseStatusException(HttpStatus.CONFLICT,"Xe không ở Hub hoạt động.");
                var now=OffsetDateTime.now();int timeout=configs.findById(1).map(SystemConfig::getReservationTimeoutMinutes).orElse(15);var end=now.plusMinutes(timeout);
                var outcome=allocator.checkAndAllocate(new ResourceAllocationService.AllocationCommand(AllocatableResourceType.VEHICLE,direct.getId(),user,AllocationMode.IMMEDIATE,"UC08",now,end,p.expectedResourceVersion(),p.expectedAllocationVersion(),null));
                var implicit=new Reservation();implicit.setCode("RS-"+UUID.randomUUID().toString().substring(0,18).toUpperCase(Locale.ROOT));implicit.setUser(user);implicit.setHub(direct.getCurrentHub());implicit.setVehicle(direct);implicit.setAllocation(outcome.allocation());implicit.setReservationType(ReservationType.VEHICLE_DIRECT_PICKUP);implicit.setStartTime(now);implicit.setEndTime(end);implicit.setExpiresAt(end);
                r=reservations.saveAndFlush(implicit);outcome.allocation().setReferenceId(r.getId());resourceVersion=outcome.newResourceVersion();reservationVersion=r.getVersion();
            }
            if(!r.getUser().getId().equals(user.getId()))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            if(r.getStatus()!=ReservationStatus.Confirmed||!List.of(ReservationType.VEHICLE_IMMEDIATE,ReservationType.VEHICLE_DIRECT_PICKUP).contains(r.getReservationType())||!r.getExpiresAt().isAfter(OffsetDateTime.now()))throw new ResponseStatusException(HttpStatus.CONFLICT,"Đặt xe không còn hiệu lực.");
            if(reservationVersion==null||!r.getVersion().equals(reservationVersion))throw new ResponseStatusException(HttpStatus.CONFLICT,"Đặt xe đã thay đổi.");
            var v=r.getVehicle(); if(!v.getCode().equalsIgnoreCase(p.vehicleCode()))throw new ResponseStatusException(HttpStatus.CONFLICT,"Mã xe không khớp đặt chỗ.");
            if(!v.getResourceVersion().equals(resourceVersion)||v.getStatus()!=VehicleStatus.Reserved||!Objects.equals(v.getActiveHoldId(),r.getAllocation().getHoldId()))throw new ResponseStatusException(HttpStatus.CONFLICT,"Trạng thái xe đã thay đổi.");
            var check=eligibility.evaluateVehicleForReserveOrPickup(v); if(!check.eligible())throw new ResponseStatusException(HttpStatus.CONFLICT,check.message());
            if(trips.existsByUserIdAndStatus(user.getId(),TripStatus.Active))throw new ResponseStatusException(HttpStatus.CONFLICT,"Bạn đang có chuyến đi đang hoạt động.");
            var startingSpace=v.getCurrentParkingSpace();
            if(startingSpace!=null){if(startingSpace.getStatus()!=ParkingSpaceStatus.Occupied)throw new ResponseStatusException(HttpStatus.CONFLICT,"Ô đỗ xuất phát có trạng thái không hợp lệ.");startingSpace.setStatus(ParkingSpaceStatus.Available);startingSpace.setActiveHoldId(null);startingSpace.setHeldByUser(null);}
            r.getAllocation().setStatus(AllocationStatus.CONSUMED); r.getAllocation().setReleasedAt(OffsetDateTime.now());
            r.setStatus(ReservationStatus.Active); r.setCheckedInAt(OffsetDateTime.now());
            v.setCurrentParkingSpace(null);v.setCurrentHub(null);v.setStatus(VehicleStatus.InUse);v.setHeldByUser(null);v.setActiveHoldId(null);v.setAllocationVersion(v.getAllocationVersion()+1);
            var t=new Trip();t.setCode("TR-"+UUID.randomUUID().toString().substring(0,18).toUpperCase(Locale.ROOT));t.setUser(user);t.setVehicle(v);t.setReservation(r);t.setStartHub(r.getHub());t.setStartParkingSpace(startingSpace);t.setStartBatteryLevel(v.getBatteryLevel());
            vehicles.saveAndFlush(v);reservations.saveAndFlush(r);var saved=trips.saveAndFlush(t);var result=view(saved);
            reservations.findByUserIdOrderByCreatedAtDesc(user.getId()).stream()
                .filter(res -> res.getReservationType() == ReservationType.PARKING_IMMEDIATE
                    && res.getStatus() == ReservationStatus.Confirmed
                    && res.getParkingSpace() != null)
                .findFirst()
                .ifPresent(cp -> {
                    OffsetDateTime extendedEnd = OffsetDateTime.now().plusHours(24);
                    cp.setExpiresAt(extendedEnd);
                    cp.setEndTime(extendedEnd);
                    if (cp.getAllocation() != null) {
                        cp.getAllocation().setEndTime(extendedEnd);
                    }
                    reservations.saveAndFlush(cp);
                });
            audit.recordAudit(user,"UC08","PICKUP","Trip",String.valueOf(saved.getId()),null,null,result);return result;
        });
    }
    @Transactional public View giveBack(String email,Return p){
        var user=actor(email);
        return commands.execute(user,"TRIP_RETURN",p.commandId(),p,200,View.class,()->returnTrip(user,p,false,null));
    }
    @Transactional public View assist(String email,AssistedReturn p){var user=actor(email);return commands.execute(user,"TRIP_ASSIST_RETURN",p.request().commandId(),p,200,View.class,()->returnTrip(user,p.request(),true,p.reason()));}
    private View returnTrip(User user,Return p,boolean assisted,String reason){
            var t=trips.findForUpdate(p.tripId()).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
            if(assisted){if(t.getUser().getStatus()!=UserStatus.Inactive)throw new ResponseStatusException(HttpStatus.CONFLICT,"Chỉ hỗ trợ chuyến đi của tài khoản bị khóa.");}
            else if(!t.getUser().getId().equals(user.getId()))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            if(t.getStatus()!=TripStatus.Active||!t.getVersion().equals(p.expectedTripVersion()))throw new ResponseStatusException(HttpStatus.CONFLICT,"Chuyến đi không còn ở phiên bản hiện tại.");
            var v=t.getVehicle();if(v.getStatus()==VehicleStatus.Charging||v.isCableConnected())throw new ResponseStatusException(HttpStatus.CONFLICT,"Xe đang sạc pin tại trụ sạc. Vui lòng chờ sạc xong và rút cáp trước khi trả xe.");if(v.getStatus()!=VehicleStatus.InUse||!v.getResourceVersion().equals(p.expectedResourceVersion()))throw new ResponseStatusException(HttpStatus.CONFLICT,"Xe đã thay đổi.");
            var h=hubs.findForUpdate(p.destinationHubId()).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
            var space=spaces.findById(p.parkingSpaceId()).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
            if(h.getOperationalStatus()!=HubOperationalStatus.ACTIVE||!space.getHub().getId().equals(h.getId())||!space.getResourceVersion().equals(p.expectedParkingVersion())||!space.getAllocationVersion().equals(p.expectedParkingAllocationVersion()))throw new ResponseStatusException(HttpStatus.CONFLICT,"Ô đỗ không còn khả dụng.");
            Reservation parkingResToComplete = null;
            var activeParkingReservation = reservations
                .findByUserIdOrderByCreatedAtDesc(t.getUser().getId())
                .stream()
                .filter(res -> res.getReservationType() == ReservationType.PARKING_IMMEDIATE
                    && res.getStatus() == ReservationStatus.Confirmed
                    && res.getParkingSpace() != null)
                .findFirst();

            if (activeParkingReservation.isPresent()) {
                var holdRes = activeParkingReservation.get();
                if (!holdRes.getParkingSpace().getId().equals(space.getId())) {
                    throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Bạn phải trả xe vào đúng ô đỗ đã được đặt trước cho chuyến đi ("
                            + holdRes.getParkingSpace().getCode() + ")."
                    );
                }
                parkingResToComplete = holdRes;
            }

            if (space.getStatus() == ParkingSpaceStatus.Available) {
                if (allocationRecords.existsByResourceTypeAndResourceIdAndStatus(
                        AllocatableResourceType.PARKING_SPACE,
                        space.getId(),
                        AllocationStatus.ACTIVE)) {
                    throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Ô đỗ đang có lịch phân bổ."
                    );
                }
            } else if (space.getStatus() == ParkingSpaceStatus.Reserved) {
                if (parkingResToComplete == null) {
                    throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Ô đỗ đã được người dùng khác giữ trước."
                    );
                }
            } else {
                throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Ô đỗ không còn khả dụng."
                );
            }
            var now=OffsetDateTime.now();space.setStatus(ParkingSpaceStatus.Occupied);space.setActiveHoldId(null);space.setHeldByUser(null);v.setCurrentHub(h);v.setCurrentParkingSpace(space);v.setLastTelemetryAt(now);
            boolean low=eligibility.requiresAutoChargingAfterReturn(v.getBatteryLevel());v.setStatus(low?VehicleStatus.WaitingForCharge:VehicleStatus.Available);v.setNeedsCharging(low);
            t.setStatus(TripStatus.Completed);t.setEndHub(h);t.setEndParkingSpace(space);t.setEndBatteryLevel(v.getBatteryLevel());t.setEndedAt(now);t.setDurationMinutes((int)Math.max(0,Duration.between(t.getStartedAt(),now).toMinutes()));
            var r=t.getReservation();r.setStatus(ReservationStatus.Completed);r.setCompletedAt(now);
            if (parkingResToComplete != null) {
                parkingResToComplete.setStatus(ReservationStatus.Completed);
                parkingResToComplete.setCompletedAt(now);
                if (parkingResToComplete.getAllocation() != null) {
                    parkingResToComplete.getAllocation().setStatus(AllocationStatus.CONSUMED);
                    parkingResToComplete.getAllocation().setReleasedAt(now);
                }
                reservations.saveAndFlush(parkingResToComplete);
            }
            spaces.saveAndFlush(space);vehicles.saveAndFlush(v);reservations.saveAndFlush(r);var result=view(trips.saveAndFlush(t));
            if (low) {
                events.publishEvent(new LowBatteryReturned(t.getId()));
            }
            audit.recordAudit(user,"UC09",assisted?"ASSIST_RETURN":"RETURN","Trip",String.valueOf(t.getId()),reason,null,result);return result;
    }
    @Transactional(readOnly=true) public Page assistance(int page,int size){if(page<0||size<1||size>100)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);var all=trips.findAll().stream().filter(t->t.getStatus()==TripStatus.Active&&t.getUser().getStatus()==UserStatus.Inactive).sorted(Comparator.comparing(Trip::getStartedAt).reversed()).toList();int from=(int)Math.min((long)page*size,all.size()),to=Math.min(from+size,all.size());return new Page(all.subList(from,to).stream().map(this::view).toList(),page,size,all.size(),(all.size()+size-1)/size);}
    @Transactional(readOnly=true) public Page history(String email,int page,int size){
        if(page<0||size<1||size>100)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var list=trips.findByUserIdOrderByStartedAtDesc(actor(email).getId());int from=(int)Math.min((long)page*size,list.size()),to=Math.min(from+size,list.size());
        return new Page(list.subList(from,to).stream().map(this::view).toList(),page,size,list.size(),(list.size()+size-1)/size);
    }
}
