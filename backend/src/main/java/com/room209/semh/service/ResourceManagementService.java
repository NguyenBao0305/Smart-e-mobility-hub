package com.room209.semh.service;

import com.room209.semh.common.enums.*;
import com.room209.semh.domain.entity.*;
import com.room209.semh.domain.repository.*;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ResourceManagementService {
    private final VehicleRepository vehicles;private final VehicleTypeRepository types;private final ChargingPointRepository points;private final HubRepository hubs;private final UserRepository users;private final AuditService audit;private final TripRepository trips;private final ReservationRepository reservations;private final ChargingSessionRepository sessions;private final ResourceAllocationRepository allocations;private final IdempotentCommandService commands;
    public ResourceManagementService(VehicleRepository vehicles,VehicleTypeRepository types,ChargingPointRepository points,HubRepository hubs,UserRepository users,AuditService audit,TripRepository trips,ReservationRepository reservations,ChargingSessionRepository sessions,ResourceAllocationRepository allocations,IdempotentCommandService commands){this.vehicles=vehicles;this.types=types;this.points=points;this.hubs=hubs;this.users=users;this.audit=audit;this.trips=trips;this.reservations=reservations;this.sessions=sessions;this.allocations=allocations;this.commands=commands;}
    public record VehicleView(Long id,String code,String licensePlate,String typeName,Long typeId,Long hubId,String hubCode,String ownershipType,String status,String readiness,Integer batteryLevel,Long resourceVersion,Long allocationVersion) {}
    public record PointView(Long id,String code,Long hubId,String hubCode,String connectorType,BigDecimal maxPowerKw,String status,String readiness,Long resourceVersion,Long allocationVersion) {}
    public record TypeView(Long id,String code,String name,BigDecimal batteryCapacityKwh,String supportedConnector,BigDecimal maxChargingPowerKw) {}
    public record Page<T>(List<T> items,int page,int size,long totalElements,int totalPages) {}
    public record CreateVehicle(@NotBlank @Size(max=30)String code,@Size(max=30)String licensePlate,@NotNull Long vehicleTypeId,@NotNull Long hubId,Long ownerUserId,OwnershipType ownershipType) {}
    public record CreatePoint(@NotBlank @Size(max=30)String code,@NotNull Long hubId,ConnectorType connectorType,@DecimalMin("0.01") @Digits(integer=4,fraction=2)BigDecimal maxPowerKw) {}
    public record CreateType(@NotBlank @Size(max=30)String code,@NotBlank @Size(max=100)String name,@NotNull @DecimalMin("0.01") @Digits(integer=4,fraction=2)BigDecimal batteryCapacityKwh,ConnectorType supportedConnector,@DecimalMin("0.01") @Digits(integer=4,fraction=2)BigDecimal maxChargingPowerKw) {}
    public record UpdateVehicle(@Size(max=30)String licensePlate,@NotNull Long vehicleTypeId,@NotNull Long expectedResourceVersion,@NotNull Long expectedAllocationVersion) {}
    public record UpdatePoint(ConnectorType connectorType,@DecimalMin("0.01") @Digits(integer=4,fraction=2)BigDecimal maxPowerKw,@NotNull Long expectedResourceVersion,@NotNull Long expectedAllocationVersion) {}
    public record Decommission(@NotBlank @Size(max=80)String commandId,@NotNull Long expectedResourceVersion,@NotNull Long expectedAllocationVersion,@NotBlank @Size(max=500)String reason) {}
    private VehicleView view(Vehicle v){return new VehicleView(v.getId(),v.getCode(),v.getLicensePlate(),v.getVehicleType().getName(),v.getVehicleType().getId(),v.getCurrentHub()==null?null:v.getCurrentHub().getId(),v.getCurrentHub()==null?null:v.getCurrentHub().getCode(),v.getOwnershipType().name(),v.getStatus().name(),v.getReadiness().name(),v.getBatteryLevel(),v.getResourceVersion(),v.getAllocationVersion());}
    private PointView view(ChargingPoint p){return new PointView(p.getId(),p.getCode(),p.getHub().getId(),p.getHub().getCode(),p.getConnectorType().name(),p.getMaxPowerKw(),p.getStatus().name(),p.getReadiness().name(),p.getResourceVersion(),p.getAllocationVersion());}
    private TypeView view(VehicleType t){return new TypeView(t.getId(),t.getCode(),t.getName(),t.getBatteryCapacityKwh(),t.getSupportedConnector().name(),t.getMaxChargingPowerKw());}
    private User actor(String email){return users.findByEmailIgnoreCase(email).orElseThrow(()->new ResponseStatusException(HttpStatus.UNAUTHORIZED));}
    private Hub hub(Long id){return hubs.findById(id).filter(h->h.getOperationalStatus()==HubOperationalStatus.ACTIVE).orElseThrow(()->new ResponseStatusException(HttpStatus.CONFLICT,"Hub không hoạt động hoặc không tồn tại."));}
    private <T> Page<T> page(List<T> all,int page,int size){if(page<0||size<1||size>100)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);int from=(int)Math.min((long)page*size,all.size()),to=Math.min(from+size,all.size());return new Page<>(all.subList(from,to),page,size,all.size(),(all.size()+size-1)/size);}
    @Transactional(readOnly=true) public Page<VehicleView> vehicles(int page,int size){return page(vehicles.findAll().stream().map(this::view).toList(),page,size);}
    @Transactional(readOnly=true) public Page<PointView> points(int page,int size){return page(points.findAll().stream().map(this::view).toList(),page,size);}
    @Transactional(readOnly=true) public Page<TypeView> types(int page,int size){return page(types.findAll().stream().map(this::view).toList(),page,size);}
    private String normalizePlate(String raw) {
        return (raw == null || raw.isBlank()) ? null : raw.strip();
    }

    @Transactional public VehicleView createVehicle(String email, CreateVehicle p) {
        if (p.ownershipType() == OwnershipType.PRIVATE || p.ownerUserId() != null)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Quản trị viên chỉ được đăng ký phương tiện thuộc đội xe dùng chung (SHARED).");
        String code = p.code().strip().toUpperCase(Locale.ROOT);
        if (vehicles.existsByCodeIgnoreCase(code))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Mã xe đã tồn tại.");
        String plate = normalizePlate(p.licensePlate());
        if (plate != null && vehicles.existsByLicensePlateIgnoreCase(plate))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Biển số xe đã tồn tại.");
        var v = new Vehicle();
        v.setCode(code);
        v.setLicensePlate(plate);
        v.setCurrentHub(hub(p.hubId()));
        v.setVehicleType(
                types.findById(p.vehicleTypeId())
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không có loại xe.")));
        v.setOwnershipType(OwnershipType.SHARED);
        v.setOwnerUser(null);
        v.setStatus(VehicleStatus.OutOfService);
        v.setReadiness(ResourceReadiness.NOT_VERIFIED);
        v.setStatusReason("NOT_VERIFIED");
        v.setBatteryLevel(null);
        var saved = vehicles.saveAndFlush(v);
        var result = view(saved);
        audit.recordAudit(actor(email), "UC25", "CREATE_VEHICLE", "Vehicle", String.valueOf(saved.getId()), null, null, result);
        return result;
    }

    @Transactional public PointView createPoint(String email, CreatePoint p) {
        String code = p.code().strip().toUpperCase(Locale.ROOT);
        if (points.existsByCodeIgnoreCase(code))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Mã cổng đã tồn tại.");
        var targetHub = hub(p.hubId());
        BigDecimal maxPower = p.maxPowerKw() != null ? p.maxPowerKw() : new BigDecimal("11.00");
        if (maxPower.compareTo(targetHub.getMaxPowerLimitKw()) > 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Công suất trụ sạc vượt quá giới hạn điện lưới của Hub.");
        var c = new ChargingPoint();
        c.setCode(code);
        c.setHub(targetHub);
        c.setConnectorType(p.connectorType() != null ? p.connectorType() : ConnectorType.STANDARD);
        c.setMaxPowerKw(maxPower);
        c.setStatus(ChargingPointStatus.OutOfService);
        c.setReadiness(ResourceReadiness.NOT_VERIFIED);
        c.setStatusReason("NOT_VERIFIED");
        var saved = points.saveAndFlush(c);
        var result = view(saved);
        audit.recordAudit(actor(email), "UC25", "CREATE_POINT", "ChargingPoint", String.valueOf(saved.getId()), null, null, result);
        return result;
    }

    @Transactional public TypeView createType(String email,CreateType p){String code=p.code().strip().toUpperCase(Locale.ROOT);if(types.existsByCodeIgnoreCase(code))throw new ResponseStatusException(HttpStatus.CONFLICT,"Mã loại xe đã tồn tại.");var t=new VehicleType();t.setCode(code);t.setName(p.name().strip());t.setBatteryCapacityKwh(p.batteryCapacityKwh());t.setSupportedConnector(p.supportedConnector()!=null?p.supportedConnector():ConnectorType.STANDARD);t.setMaxChargingPowerKw(p.maxChargingPowerKw()!=null?p.maxChargingPowerKw():new BigDecimal("11.00"));var saved=types.saveAndFlush(t);var result=view(saved);audit.recordAudit(actor(email),"UC25","CREATE_VEHICLE_TYPE","VehicleType",String.valueOf(saved.getId()),null,null,result);return result;}
    private void versions(Long current,Long currentAllocation,Long expected,Long expectedAllocation){if(!current.equals(expected)||!currentAllocation.equals(expectedAllocation))throw new ResponseStatusException(HttpStatus.CONFLICT,"Tài nguyên hoặc lịch đã thay đổi.");}
    private boolean vehicleBusy(Vehicle v){return v.isCableConnected()||List.of(VehicleStatus.Reserved,VehicleStatus.InUse,VehicleStatus.Charging).contains(v.getStatus())||trips.existsByVehicleIdAndStatus(v.getId(),TripStatus.Active)||reservations.existsByVehicleIdAndStatusIn(v.getId(),List.of(ReservationStatus.Confirmed,ReservationStatus.Active))||sessions.existsByVehicleIdAndStatusIn(v.getId(),List.of(ChargingSessionStatus.Queued,ChargingSessionStatus.Scheduled,ChargingSessionStatus.Active,ChargingSessionStatus.Paused))||allocations.existsByResourceTypeAndResourceIdAndStatus(AllocatableResourceType.VEHICLE,v.getId(),AllocationStatus.ACTIVE);}
    private boolean pointBusy(ChargingPoint p){return p.isCableConnected()||p.getConnectedVehicle()!=null||p.getHeldSessionId()!=null||p.getCurrentPowerKw().signum()!=0||List.of(ChargingPointStatus.Reserved,ChargingPointStatus.Occupied).contains(p.getStatus())||sessions.existsByChargingPointIdAndStatusIn(p.getId(),List.of(ChargingSessionStatus.Queued,ChargingSessionStatus.Scheduled,ChargingSessionStatus.Active,ChargingSessionStatus.Paused))||allocations.existsByResourceTypeAndResourceIdAndStatus(AllocatableResourceType.CHARGING_POINT,p.getId(),AllocationStatus.ACTIVE);}

    @Transactional public VehicleView updateVehicle(String email, Long id, UpdateVehicle p) {
        var v = vehicles.findForUpdate(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        versions(v.getResourceVersion(), v.getAllocationVersion(), p.expectedResourceVersion(), p.expectedAllocationVersion());
        if (v.getReadiness() == ResourceReadiness.DECOMMISSIONED || vehicleBusy(v))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Xe đang có giao dịch hoặc đã ngừng khai thác.");
        String plate = normalizePlate(p.licensePlate());
        if (plate != null
                && (v.getLicensePlate() == null || !plate.equalsIgnoreCase(v.getLicensePlate()))
                && vehicles.existsByLicensePlateIgnoreCase(plate))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Biển số xe đã tồn tại.");
        var before = view(v);
        v.setLicensePlate(plate);
        v.setVehicleType(types.findById(p.vehicleTypeId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        var result = view(vehicles.saveAndFlush(v));
        audit.recordAudit(actor(email), "UC25", "UPDATE_VEHICLE", "Vehicle", String.valueOf(id), null, before, result);
        return result;
    }

    @Transactional public PointView updatePoint(String email, Long id, UpdatePoint p) {
        var point = points.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        versions(point.getResourceVersion(), point.getAllocationVersion(), p.expectedResourceVersion(), p.expectedAllocationVersion());
        if (point.getReadiness() == ResourceReadiness.DECOMMISSIONED || pointBusy(point))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cổng đang có giao dịch hoặc đã ngừng khai thác.");
        if (p.maxPowerKw() != null && p.maxPowerKw().compareTo(point.getHub().getMaxPowerLimitKw()) > 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Công suất trụ sạc vượt quá giới hạn điện lưới của Hub.");
        var before = view(point);
        if (p.connectorType() != null) point.setConnectorType(p.connectorType());
        if (p.maxPowerKw() != null) point.setMaxPowerKw(p.maxPowerKw());
        var result = view(points.saveAndFlush(point));
        audit.recordAudit(actor(email), "UC25", "UPDATE_POINT", "ChargingPoint", String.valueOf(id), null, before, result);
        return result;
    }
    @Transactional public VehicleView decommissionVehicle(String email,Long id,Decommission p){var user=actor(email);return commands.execute(user,"DECOMMISSION_VEHICLE",p.commandId(),List.of(id,p),200,VehicleView.class,()->{var v=vehicles.findForUpdate(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));versions(v.getResourceVersion(),v.getAllocationVersion(),p.expectedResourceVersion(),p.expectedAllocationVersion());if(vehicleBusy(v))throw new ResponseStatusException(HttpStatus.CONFLICT,"Xe vẫn có giao dịch hoặc kết nối đang hoạt động.");var before=view(v);v.setReadiness(ResourceReadiness.DECOMMISSIONED);v.setStatus(VehicleStatus.OutOfService);v.setStatusReason("DECOMMISSIONED");var result=view(vehicles.saveAndFlush(v));audit.recordAudit(user,"UC25","DECOMMISSION_VEHICLE","Vehicle",String.valueOf(id),p.reason(),before,result);return result;});}
    @Transactional public PointView decommissionPoint(String email,Long id,Decommission p){var user=actor(email);return commands.execute(user,"DECOMMISSION_POINT",p.commandId(),List.of(id,p),200,PointView.class,()->{var point=points.findById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));versions(point.getResourceVersion(),point.getAllocationVersion(),p.expectedResourceVersion(),p.expectedAllocationVersion());if(pointBusy(point))throw new ResponseStatusException(HttpStatus.CONFLICT,"Cổng vẫn có lịch, phiên hoặc cáp đang kết nối.");var before=view(point);point.setReadiness(ResourceReadiness.DECOMMISSIONED);point.setStatus(ChargingPointStatus.OutOfService);point.setStatusReason("DECOMMISSIONED");var result=view(points.saveAndFlush(point));audit.recordAudit(user,"UC25","DECOMMISSION_POINT","ChargingPoint",String.valueOf(id),p.reason(),before,result);return result;});}
    @Transactional public VehicleView recommissionVehicle(String email,Long id,Decommission p){var user=actor(email);return commands.execute(user,"RECOMMISSION_VEHICLE",p.commandId(),List.of(id,p),200,VehicleView.class,()->{var v=vehicles.findForUpdate(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));versions(v.getResourceVersion(),v.getAllocationVersion(),p.expectedResourceVersion(),p.expectedAllocationVersion());if(v.getReadiness()!=ResourceReadiness.DECOMMISSIONED)throw new ResponseStatusException(HttpStatus.CONFLICT,"Xe chưa ngừng khai thác.");var before=view(v);v.setReadiness(ResourceReadiness.VERIFIED);v.setStatus(VehicleStatus.Available);v.setStatusReason("VERIFIED");var result=view(vehicles.saveAndFlush(v));audit.recordAudit(user,"UC25","RECOMMISSION_VEHICLE","Vehicle",String.valueOf(id),p.reason(),before,result);return result;});}
    @Transactional public PointView recommissionPoint(String email,Long id,Decommission p){var user=actor(email);return commands.execute(user,"RECOMMISSION_POINT",p.commandId(),List.of(id,p),200,PointView.class,()->{var point=points.findById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));versions(point.getResourceVersion(),point.getAllocationVersion(),p.expectedResourceVersion(),p.expectedAllocationVersion());if(point.getReadiness()!=ResourceReadiness.DECOMMISSIONED)throw new ResponseStatusException(HttpStatus.CONFLICT,"Cổng chưa ngừng khai thác.");var before=view(point);point.setReadiness(ResourceReadiness.VERIFIED);point.setStatus(ChargingPointStatus.Available);point.setStatusReason("VERIFIED");var result=view(points.saveAndFlush(point));audit.recordAudit(user,"UC25","RECOMMISSION_POINT","ChargingPoint",String.valueOf(id),p.reason(),before,result);return result;});}
}
