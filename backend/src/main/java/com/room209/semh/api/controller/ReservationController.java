package com.room209.semh.api.controller;

import com.room209.semh.service.LocalReservationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.time.OffsetDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/v1/reservations")
public class ReservationController {
    private final LocalReservationService service;

    public ReservationController(LocalReservationService service) {
        this.service = service;
    }

    public record VehicleRequest(@NotBlank @Size(max = 80) String commandId, @NotNull Long vehicleId,
            @NotNull Long expectedResourceVersion, @NotNull Long expectedAllocationVersion) {
    }

    public record ParkingRequest(@NotBlank @Size(max = 80) String commandId, @NotNull Long parkingSpaceId,
            @NotNull Long expectedResourceVersion, @NotNull Long expectedAllocationVersion) {
    }

    public record CancelRequest(@NotBlank @Size(max = 80) String commandId, @NotNull Long expectedVersion) {
    }

    public record AdvanceRequest(@NotBlank @Size(max = 80) String commandId, @NotNull Long vehicleId,
            @NotNull Long parkingSpaceId,
            @NotNull OffsetDateTime startTime, @NotNull OffsetDateTime endTime, @NotNull Long expectedResourceVersion,
            @NotNull Long expectedAllocationVersion) {
    }

    @PostMapping("/vehicle")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('Student','PrivateEVOwner')")
    public LocalReservationService.View vehicle(Authentication auth, @Valid @RequestBody VehicleRequest r) {
        return service.create(auth.getName(), true, r.vehicleId(), r.expectedResourceVersion(),
                r.expectedAllocationVersion(), r.commandId());
    }

    @PostMapping("/parking")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('Student','PrivateEVOwner')")
    public LocalReservationService.View parking(Authentication auth, @Valid @RequestBody ParkingRequest r) {
        return service.create(auth.getName(), false, r.parkingSpaceId(), r.expectedResourceVersion(),
                r.expectedAllocationVersion(), r.commandId());
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAnyRole('Student','PrivateEVOwner')")
    public LocalReservationService.View cancel(Authentication auth, @PathVariable Long id,
            @Valid @RequestBody CancelRequest r) {
        return service.cancel(auth.getName(), id, r.expectedVersion(), r.commandId());
    }

    @GetMapping("/history")
    @PreAuthorize("hasAnyRole('Student','PrivateEVOwner')")
    public LocalReservationService.Page history(Authentication auth, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return service.history(auth.getName(), page, size);
    }

    @GetMapping("/parking/options")
    @PreAuthorize("hasRole('PrivateEVOwner')")
    public List<LocalReservationService.ParkingOption> options(Authentication auth, @RequestParam Long vehicleId,
            @RequestParam Long hubId, @RequestParam OffsetDateTime startTime, @RequestParam OffsetDateTime endTime) {
        return service.parkingOptions(auth.getName(), vehicleId, hubId, startTime, endTime);
    }

    @PostMapping("/parking/advance")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('PrivateEVOwner')")
    public LocalReservationService.View advance(Authentication auth, @Valid @RequestBody AdvanceRequest p) {
        return service.advance(auth.getName(), p.vehicleId(), p.parkingSpaceId(), p.startTime(), p.endTime(),
                p.expectedResourceVersion(), p.expectedAllocationVersion(), p.commandId());
    }

    @PostMapping("/{id}/fallback")
    @PreAuthorize("hasRole('PrivateEVOwner')")
    public LocalReservationService.View fallback(Authentication auth, @PathVariable Long id) {
        return service.reallocateFallback(auth.getName(), id);
    }

    @PostMapping("/{id}/check-in")
    @PreAuthorize("hasRole('PrivateEVOwner')")
    public LocalReservationService.View checkIn(Authentication auth, @PathVariable Long id,
            @Valid @RequestBody CancelRequest r) {
        return service.checkInParking(auth.getName(), id, r.expectedVersion(), r.commandId());
    }

    @PostMapping("/{id}/check-out")
    @PreAuthorize("hasRole('PrivateEVOwner')")
    public LocalReservationService.View checkOut(Authentication auth, @PathVariable Long id,
            @Valid @RequestBody CancelRequest r) {
        return service.checkOutParking(auth.getName(), id, r.expectedVersion(), r.commandId());
    }
}
