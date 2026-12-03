package com.room209.semh.api.controller;

import com.room209.semh.domain.entity.Hub;
import com.room209.semh.domain.repository.HubRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.util.List;
import com.room209.semh.domain.repository.ParkingSpaceRepository;
import com.room209.semh.domain.repository.UserRepository;
import com.room209.semh.domain.entity.ParkingSpace;
import com.room209.semh.service.AuditService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.Authentication;
import com.room209.semh.common.enums.*;
import com.room209.semh.domain.repository.*;
import com.room209.semh.service.IdempotentCommandService;
import java.time.OffsetDateTime;

/** UC24 read-only list; write operations remain unavailable until guarded transactions exist. */
@RestController
@RequestMapping("/api/v1/admin/hubs")
public class AdminHubController {
    private final HubRepository hubs;
    private final ParkingSpaceRepository spaces;
    private final UserRepository users;
    private final AuditService audit;
    private final VehicleRepository vehicles;private final ChargingPointRepository points;private final ChargingSessionRepository sessions;private final ReservationRepository reservations;private final ResourceAllocationRepository allocations;private final IdempotentCommandService commands;
    public AdminHubController(HubRepository hubs,ParkingSpaceRepository spaces,UserRepository users,AuditService audit,VehicleRepository vehicles,ChargingPointRepository points,ChargingSessionRepository sessions,ReservationRepository reservations,ResourceAllocationRepository allocations,IdempotentCommandService commands) { this.hubs=hubs; this.spaces=spaces; this.users=users; this.audit=audit;this.vehicles=vehicles;this.points=points;this.sessions=sessions;this.reservations=reservations;this.allocations=allocations;this.commands=commands; }
    public record HubView(Long id, String code, String name, String location, Double latitude, Double longitude, int parkingCapacity,
                          BigDecimal maxPowerLimitKw, String operationalStatus, Long version) {}
    public record HubPage(List<HubView> items, int page, int size, long totalElements, int totalPages) {}
    public record HubCreate(@NotBlank @Size(max=20) @Pattern(regexp="[A-Za-z0-9_-]+") String code,
        @NotBlank @Size(max=120) String name, @NotBlank @Size(max=255) String location,
        Double latitude, Double longitude,
        @NotNull @Min(1) @Max(500) Integer parkingCapacity,
        @DecimalMin(value="0.01") @Digits(integer=6,fraction=2) BigDecimal maxPowerLimitKw) {}
    public record HubUpdate(@NotBlank @Size(max=120) String name, @NotBlank @Size(max=255) String location,
        Double latitude, Double longitude,
        @DecimalMin(value="0.01") @Digits(integer=6,fraction=2) BigDecimal maxPowerLimitKw, @NotNull Long expectedVersion) {}
    public record Decommission(@NotBlank @Size(max=80)String commandId,@NotNull Long expectedVersion,@NotBlank @Size(max=500)String reason) {}
    public record SpaceRequest(@NotBlank @Size(max=30)String code,@NotNull Long expectedVersion) {}
    public record SpaceView(Long id,String code,String status,Long resourceVersion,Long allocationVersion) {}
    @GetMapping
    @Transactional(readOnly=true)
    public HubPage list(@RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="10") int size) {
        if (page < 0 || size < 1 || size > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Phân trang không hợp lệ");
        var found=hubs.findAll(PageRequest.of(page,size,Sort.by("id")));
        var items=found.getContent().stream().map(this::view).toList();
        return new HubPage(items,page,size,found.getTotalElements(),found.getTotalPages());
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) @Transactional
    public HubView create(Authentication authentication,@Valid @RequestBody HubCreate input) {
        String code=input.code().strip().toUpperCase(java.util.Locale.ROOT);
        if(hubs.existsByCodeIgnoreCase(code)) throw new ResponseStatusException(HttpStatus.CONFLICT,"Mã Hub đã tồn tại.");
        var hub=new Hub(); hub.setCode(code); hub.setName(input.name().strip()); hub.setLocation(input.location().strip());
        hub.setLatitude(input.latitude() != null ? input.latitude() : 10.8750);
        hub.setLongitude(input.longitude() != null ? input.longitude() : 106.8000);
        hub.setParkingCapacity(input.parkingCapacity()); hub.setMaxPowerLimitKw(input.maxPowerLimitKw() != null ? input.maxPowerLimitKw() : new BigDecimal("100.00"));
        var saved=hubs.saveAndFlush(hub);
        for(int i=1;i<=input.parkingCapacity();i++){
            var p=new ParkingSpace();
            p.setHub(saved);
            p.setCode(code+"-P"+String.format("%03d",i));
            p.setStatus(ParkingSpaceStatus.Available);
            p.setReadiness(ResourceReadiness.VERIFIED);
            p.setTelemetrySource("SIMULATED");
            p.setLastUpdatedAt(OffsetDateTime.now());
            spaces.save(p);
        }
        spaces.flush(); var result=view(saved);
        var actor=users.findByEmailIgnoreCase(authentication.getName()).orElseThrow(); audit.recordAudit(actor,"UC24","CREATE_HUB","Hub",String.valueOf(saved.getId()),null,null,result);
        return result;
    }
    @PutMapping("/{id}") @Transactional
    public HubView update(Authentication authentication,@PathVariable Long id,@Valid @RequestBody HubUpdate input) {
        var hub=hubs.findById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
        if(!hub.getVersion().equals(input.expectedVersion())) throw new ResponseStatusException(HttpStatus.CONFLICT,"Hub đã thay đổi, hãy tải lại.");
        var old=view(hub); hub.setName(input.name().strip()); hub.setLocation(input.location().strip());
        if(input.latitude()!=null) hub.setLatitude(input.latitude());
        if(input.longitude()!=null) hub.setLongitude(input.longitude());
        if(input.maxPowerLimitKw()!=null) hub.setMaxPowerLimitKw(input.maxPowerLimitKw());
        var result=view(hubs.saveAndFlush(hub)); var actor=users.findByEmailIgnoreCase(authentication.getName()).orElseThrow();
        audit.recordAudit(actor,"UC24","UPDATE_HUB","Hub",String.valueOf(id),null,old,result); return result;
    }
    @GetMapping("/{id}/parking-spaces") @Transactional(readOnly=true)
    public List<SpaceView> spaces(@PathVariable Long id){if(!hubs.existsById(id))throw new ResponseStatusException(HttpStatus.NOT_FOUND);return spaces.findByHubIdOrderByCodeAsc(id).stream().map(s->new SpaceView(s.getId(),s.getCode(),s.getStatus().name(),s.getResourceVersion(),s.getAllocationVersion())).toList();}
    @PostMapping("/{id}/parking-spaces") @ResponseStatus(HttpStatus.CREATED) @Transactional
    public SpaceView addSpace(Authentication authentication,@PathVariable Long id,@Valid @RequestBody SpaceRequest p){var h=hubs.findForUpdate(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));if(!h.getVersion().equals(p.expectedVersion())||h.getOperationalStatus()!=HubOperationalStatus.ACTIVE)throw new ResponseStatusException(HttpStatus.CONFLICT,"Hub đã thay đổi hoặc ngừng hoạt động.");if(spaces.findByCodeIgnoreCase(p.code()).isPresent())throw new ResponseStatusException(HttpStatus.CONFLICT,"Mã ô đỗ đã tồn tại.");var s=new ParkingSpace();s.setHub(h);s.setCode(p.code().strip().toUpperCase(java.util.Locale.ROOT));s.setStatus(ParkingSpaceStatus.Available);s.setReadiness(ResourceReadiness.VERIFIED);s.setTelemetrySource("SIMULATED");s.setLastUpdatedAt(OffsetDateTime.now());var saved=spaces.saveAndFlush(s);h.setParkingCapacity(h.getParkingCapacity()+1);hubs.saveAndFlush(h);var result=new SpaceView(saved.getId(),saved.getCode(),saved.getStatus().name(),saved.getResourceVersion(),saved.getAllocationVersion());audit.recordAudit(users.findByEmailIgnoreCase(authentication.getName()).orElseThrow(),"UC24","ADD_PARKING_SPACE","ParkingSpace",String.valueOf(saved.getId()),null,null,result);return result;}
    @PostMapping("/{id}/decommission") @Transactional
    public HubView decommission(Authentication authentication,@PathVariable Long id,@Valid @RequestBody Decommission p){var user=users.findByEmailIgnoreCase(authentication.getName()).orElseThrow();return commands.execute(user,"DECOMMISSION_HUB",p.commandId(),List.of(id,p),200,HubView.class,()->{
        var h=hubs.findForUpdate(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));if(!h.getVersion().equals(p.expectedVersion())||h.getOperationalStatus()!=HubOperationalStatus.ACTIVE)throw new ResponseStatusException(HttpStatus.CONFLICT,"Hub đã thay đổi hoặc đã ngừng hoạt động.");
        if(vehicles.countByCurrentHubId(id)>0||reservations.existsByHubIdAndStatusIn(id,List.of(ReservationStatus.Confirmed,ReservationStatus.Active)))throw new ResponseStatusException(HttpStatus.CONFLICT,"Hub còn xe hoặc đặt chỗ đang hoạt động.");
        var hubSpaces = spaces.findByHubIdOrderByCodeAsc(id);
        for (var s : hubSpaces) {
            if (s.getStatus() == ParkingSpaceStatus.Occupied
                    || s.getStatus() == ParkingSpaceStatus.Reserved
                    || allocations.existsByResourceTypeAndResourceIdAndStatus(
                            AllocatableResourceType.PARKING_SPACE, s.getId(), AllocationStatus.ACTIVE)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Hub còn ô đỗ có giao dịch hoặc lịch.");
            }
        }
        var hubPoints = points.findByHubIdOrderByCodeAsc(id);
        for (var c : hubPoints) {
            if (c.isCableConnected()
                    || c.getHeldSessionId() != null
                    || c.getStatus() == ChargingPointStatus.Occupied
                    || c.getStatus() == ChargingPointStatus.Reserved
                    || sessions.existsByChargingPointIdAndStatusIn(
                            c.getId(),
                            List.of(
                                    ChargingSessionStatus.Queued,
                                    ChargingSessionStatus.Scheduled,
                                    ChargingSessionStatus.Active,
                                    ChargingSessionStatus.Paused))
                    || allocations.existsByResourceTypeAndResourceIdAndStatus(
                            AllocatableResourceType.CHARGING_POINT, c.getId(), AllocationStatus.ACTIVE)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Hub còn cổng sạc có giao dịch hoặc kết nối.");
            }
        }
        var before = view(h);
        h.setOperationalStatus(HubOperationalStatus.DECOMMISSIONED);
        for (var s : hubSpaces) {
            if (s.getStatus() != ParkingSpaceStatus.OutOfService) {
                s.setStatus(ParkingSpaceStatus.OutOfService);
                spaces.save(s);
            }
        }
        for (var c : hubPoints) {
            if (c.getReadiness() != ResourceReadiness.DECOMMISSIONED
                    && c.getStatus() != ChargingPointStatus.OutOfService) {
                c.setStatus(ChargingPointStatus.OutOfService);
                c.setStatusReason("HUB_DECOMMISSIONED");
                points.save(c);
            }
        }
        var result = view(hubs.saveAndFlush(h));
        audit.recordAudit(user, "UC24", "DECOMMISSION_HUB", "Hub", String.valueOf(id), p.reason(), before, result);
        return result;
    });}
    private HubView view(Hub h) {
        return new HubView(h.getId(),h.getCode(),h.getName(),h.getLocation(),h.getLatitude(),h.getLongitude(),h.getParkingCapacity(),h.getMaxPowerLimitKw(),h.getOperationalStatus().name(),h.getVersion());
    }
    @PostMapping("/{id}/recommission") @Transactional
    public HubView recommission(Authentication authentication,@PathVariable Long id,@Valid @RequestBody Decommission p){var user=users.findByEmailIgnoreCase(authentication.getName()).orElseThrow();return commands.execute(user,"RECOMMISSION_HUB",p.commandId(),List.of(id,p),200,HubView.class,()->{
        var h=hubs.findForUpdate(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));if(!h.getVersion().equals(p.expectedVersion())||h.getOperationalStatus()!=HubOperationalStatus.DECOMMISSIONED)throw new ResponseStatusException(HttpStatus.CONFLICT,"Hub đã thay đổi hoặc đang hoạt động.");
        var before=view(h);h.setOperationalStatus(HubOperationalStatus.ACTIVE);
        for (var s : spaces.findByHubIdOrderByCodeAsc(id)) {
            if (s.getStatus() == ParkingSpaceStatus.OutOfService && s.getReadiness() == ResourceReadiness.VERIFIED) {
                s.setStatus(ParkingSpaceStatus.Available);
                spaces.save(s);
            }
        }
        for (var c : points.findByHubIdOrderByCodeAsc(id)) {
            if (c.getStatus() == ChargingPointStatus.OutOfService
                    && c.getReadiness() == ResourceReadiness.VERIFIED
                    && "HUB_DECOMMISSIONED".equals(c.getStatusReason())) {
                c.setStatus(ChargingPointStatus.Available);
                c.setStatusReason("OK");
                points.save(c);
            }
        }
        var result=view(hubs.saveAndFlush(h));audit.recordAudit(user,"UC24","RECOMMISSION_HUB","Hub",String.valueOf(id),p.reason(),before,result);return result;
    });}
}
