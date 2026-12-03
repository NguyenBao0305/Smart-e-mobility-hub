package com.room209.semh.api.controller;

import com.room209.semh.service.TripService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/trips")
@PreAuthorize("hasAnyRole('Student','PrivateEVOwner')")
public class TripController {
    private final TripService service;

    public TripController(TripService service) {
        this.service = service;
    }

    @PostMapping("/pickup")
    @ResponseStatus(HttpStatus.CREATED)
    public TripService.View pickup(Authentication auth, @Valid @RequestBody TripService.Pickup p) {
        return service.pickup(auth.getName(), p);
    }

    @PostMapping("/return")
    public TripService.View giveBack(Authentication auth, @Valid @RequestBody TripService.Return p) {
        return service.giveBack(auth.getName(), p);
    }

    @GetMapping("/history")
    public TripService.Page history(Authentication auth, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return service.history(auth.getName(), page, size);
    }
}
