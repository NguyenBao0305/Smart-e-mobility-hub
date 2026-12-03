package com.room209.semh.api.controller;

import com.room209.semh.api.dto.common.PageResponse;
import com.room209.semh.common.Db;
import com.room209.semh.common.Views;
import com.room209.semh.common.enums.*;
import com.room209.semh.domain.policy.ResourceEligibilityPolicy;
import com.room209.semh.domain.repository.*;
import com.room209.semh.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController @RequestMapping("/api/v1/charging")
public class StudentChargingController {
  private final Db db; private final CurrentUser current; private final VehicleRepository vehicles;
  private final ChargingPointRepository points; private final HubRepository hubs;
  private final ResourceAllocationRepository allocations; private final ResourceEligibilityPolicy eligibility;
  public StudentChargingController(Db db,CurrentUser current,VehicleRepository vehicles,ChargingPointRepository points,HubRepository hubs,ResourceAllocationRepository allocations,ResourceEligibilityPolicy eligibility) {
    this.db=db;this.current=current;this.vehicles=vehicles;this.points=points;this.hubs=hubs;this.allocations=allocations;this.eligibility=eligibility;
  }
  @GetMapping("/sessions") @PreAuthorize("hasAnyRole('Student','PrivateEVOwner')") @Transactional(readOnly=true)
  public Object mine(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="10") int size) {
    return PageResponse.of(db.rows("select s.*,v.code vehicle_code,v.battery_level current_battery_level,h.code hub_code,p.code point_code,p.cable_connected,p.current_power_kw from charging_sessions s join vehicles v on v.id=s.vehicle_id join hubs h on h.id=s.hub_id left join charging_points p on p.id=s.charging_point_id where s.user_id=? order by s.queued_at desc,s.id desc",current.get().id()).stream().map(Views::session).toList(),page,size);
  }
  public record Options(@NotNull Long vehicleId,@NotNull Long hubId,@NotNull OffsetDateTime startTime,@NotNull OffsetDateTime endTime) {}
  public record PointOption(Long id,String code,String status,String connectorType,Long resourceVersion,Long allocationVersion) {}
  @PostMapping("/schedules/options") @PreAuthorize("hasRole('PrivateEVOwner')") @Transactional(readOnly=true)
  public List<PointOption> options(@Valid @RequestBody Options p) {
    var v=vehicles.findById(p.vehicleId()).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
    if(v.getOwnerUser()==null || !v.getOwnerUser().getId().equals(current.get().id()) || v.getOwnershipType()!=OwnershipType.PRIVATE) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    var start=p.startTime().truncatedTo(java.time.temporal.ChronoUnit.MICROS);var end=p.endTime().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    if(!start.isAfter(OffsetDateTime.now())||!end.isAfter(start)||java.time.Duration.between(start,end).toMinutes()>240) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Khoảng giờ không hợp lệ.");
    hubs.findById(p.hubId()).filter(h->h.getOperationalStatus()==HubOperationalStatus.ACTIVE).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
    long activeSessions = db.count(
        "select count(*) from charging_sessions where (vehicle_id=? or user_id=?) and status in ('Scheduled','Active','Queued','PendingApproval','Paused')",
        v.getId(), current.get().id());
    if (activeSessions > 0) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT,
          "Xe cá nhân đang có một lịch sạc chưa kết thúc. Vui lòng hoàn tất hoặc hủy lịch sạc hiện tại trước khi đặt lịch mới.");
    }
    ConnectorType requiredConnector = v.getVehicleType() == null ? null : v.getVehicleType().getSupportedConnector();
    return points.findByHubIdOrderByCodeAsc(p.hubId()).stream().filter(c->eligibility.evaluateChargingPoint(c,requiredConnector,AllocationMode.FUTURE).eligible()).filter(c->allocations.findOverlappingActiveAllocations(AllocatableResourceType.CHARGING_POINT,c.getId(),start,end).isEmpty()).map(c->new PointOption(c.getId(),c.getCode(),c.getStatus().name(),c.getConnectorType().name(),c.getResourceVersion(),c.getAllocationVersion())).toList();
  }
}
